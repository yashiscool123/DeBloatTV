package com.debloattv.app;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.zip.CRC32;

/**
 * Small ADB client. The app connects to its own device's adbd on 127.0.0.1:5555 and would get the
 * same rights as `adb shell` (uid 2000), the only way a normal app could run pm/settings commands
 * without root. The first connection shows "Allow USB debugging?" on the TV; the key is then
 * remembered by the device.
 *
 * <p>Local access is <em>enforced</em>: the socket's source address is bound to 127.0.0.1, any other
 * host is rejected outright, and every failed attempt closes its socket. Amazon's Fire OS drops ADB
 * connections that start on the device itself (CVE-2024-27350), so a session that is accepted at the
 * TCP level but never answered is reported as that block instead of a bare
 * {@code SocketTimeoutException}; see {@link Shell} for the once-per-10-minutes back-off.</p>
 */
public final class Adb {

    public interface Log {
        void line(String text);
    }

    /** The only host this client may talk to: the app is an on-device client, never a LAN one. */
    public static final String LOCAL_HOST = "127.0.0.1";

    private static final int CONNECT_TIMEOUT_MS = 2000;
    private static final int READ_TIMEOUT_MS = 4000;
    /** Once the TV shows "Allow USB debugging?" a person needs time to fetch the remote. */
    private static final int AUTHORIZE_TIMEOUT_MS = 20000;

    private static final int A_CNXN = 0x4e584e43;
    private static final int A_AUTH = 0x48545541;
    private static final int A_OPEN = 0x4e45504f;
    private static final int A_OKAY = 0x59414b4f;
    private static final int A_CLSE = 0x45534c43;
    private static final int A_WRTE = 0x45545257;

    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private int nextLocalId = 1;

    private Adb(Socket socket) throws IOException {
        this.socket = socket;
        this.in = new BufferedInputStream(socket.getInputStream());
        this.out = new BufferedOutputStream(socket.getOutputStream());
    }

    private static final String TAG = "DebloatTV";

    public static Adb open(String host, int port, PrivateKey privateKey, RSAPublicKey publicKey,
                           Log log) throws Exception {
        if (!LOCAL_HOST.equals(host)) {
            // Enforced, not assumed: no session may leave the device or dial the LAN address.
            throw new IOException("refusing non-local ADB host " + host);
        }
        Socket socket = new Socket();
        boolean connected = false;
        try {
            socket.bind(new InetSocketAddress(InetAddress.getByName(LOCAL_HOST), 0));
            android.util.Log.i(TAG, "adb: connecting to " + host + ":" + port + " from " + LOCAL_HOST);
            log.line("ADB: connecting to " + host + ":" + port + " from " + LOCAL_HOST);
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            connected = true;
            android.util.Log.i(TAG, "adb: tcp connected");
            log.line("ADB: tcp connected");
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(READ_TIMEOUT_MS);
            Adb client = new Adb(socket);
            client.handshake(host, privateKey, publicKey, log);
            return client;
        } catch (SocketTimeoutException silence) {
            closeQuietly(socket);
            throw new IOException(connected
                    ? host + ":" + port + " accepted the connection but adbd sent no ADB packet within "
                      + READ_TIMEOUT_MS + " ms"
                    : host + ":" + port + " did not accept a TCP connection within "
                      + CONNECT_TIMEOUT_MS + " ms", silence);
        } catch (Exception failure) {
            // A failed handshake used to leave its socket open; those half-open sockets are what
            // pile up in adbd's queue and wedge it for the PC as well.
            closeQuietly(socket);
            throw failure;
        }
    }

    private void handshake(String host, PrivateKey privateKey, RSAPublicKey publicKey, Log log)
            throws Exception {
        send(A_CNXN, 0x01000000, 4096, "host::\0".getBytes("UTF-8"));
        boolean sentSignature = false;
        boolean sawAuthRequest = false;
        long deadline = System.currentTimeMillis() + 8000L;

        try {
            while (System.currentTimeMillis() < deadline) {
                Packet packet = read();
                if (packet == null) {
                    throw new IOException("adbd closed the connection during authentication");
                }
                android.util.Log.i(TAG, "adb packet: " + Integer.toHexString(packet.cmd)
                        + " arg0=" + packet.arg0 + " len=" + packet.data.length);
                if (packet.cmd == A_CNXN) {
                    log.line("ADB: connected via " + host);
                    return;
                }
                if (packet.cmd == A_AUTH) {
                    sawAuthRequest = true;
                    if (packet.arg0 == 1 && !sentSignature) {
                        Signature signer = Signature.getInstance("SHA1withRSA");
                        signer.initSign(privateKey);
                        signer.update(packet.data);
                        send(A_AUTH, 2, 0, signer.sign());
                        sentSignature = true;
                        socket.setSoTimeout(AUTHORIZE_TIMEOUT_MS);
                        deadline = System.currentTimeMillis() + AUTHORIZE_TIMEOUT_MS;
                        log.line("ADB: sent signature");
                    } else {
                        String base64 = android.util.Base64.encodeToString(encodePublicKey(publicKey),
                                android.util.Base64.NO_WRAP);
                        send(A_AUTH, 3, 0, (base64 + "\0").getBytes("US-ASCII"));
                        log.line("ADB: this device does not know this app's key yet.");
                        log.line("ADB: accept the \"Allow USB debugging?\" prompt on the TV with the remote.");
                    }
                }
            }
        } catch (SocketTimeoutException silence) {
            if (sentSignature) {
                throw new IOException("adbd asked for this app's key and then stopped answering; accept "
                        + "\"Allow USB debugging?\" on the TV and press Reconnect", silence);
            }
            throw new IOException(sawAuthRequest
                    ? "adbd asked for this app's key but never sent a device name"
                    : "adbd accepted the connection but sent no ADB packet", silence);
        }
        throw new IOException("timed out waiting for authorization");
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    /** Runs one shell command and returns its combined output (shell v1, so no exit code). */
    public String shell(String command, long timeoutMs) throws IOException {
        int localId = nextLocalId++;
        send(A_OPEN, localId, 0, (command + "\0").getBytes("UTF-8"));

        int remoteId = -1;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        long deadline = System.currentTimeMillis() + timeoutMs;
        socket.setSoTimeout((int) Math.max(2500, timeoutMs));

        while (System.currentTimeMillis() < deadline) {
            Packet packet;
            try {
                packet = read();
            } catch (java.net.SocketTimeoutException timeout) {
                break;
            }
            if (packet == null) {
                break;
            }
            if (packet.cmd == A_OKAY) {
                if (remoteId < 0 && packet.arg1 == localId) {
                    remoteId = packet.arg0;
                }
            } else if (packet.cmd == A_WRTE) {
                if (remoteId < 0) {
                    remoteId = packet.arg0;
                }
                buffer.write(packet.data);
                send(A_OKAY, localId, remoteId, new byte[0]);
            } else if (packet.cmd == A_CLSE) {
                if (packet.arg1 == localId || packet.arg0 == remoteId) {
                    break;
                }
            }
        }

        try {
            send(A_CLSE, localId, remoteId < 0 ? 0 : remoteId, new byte[0]);
        } catch (IOException ignored) {
        }
        return buffer.toString("UTF-8");
    }

    public void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    private static byte[] encodePublicKey(RSAPublicKey key) {
        byte[] modulus = stripLeadingZero(key.getModulus().toByteArray());
        BigInteger exponent = key.getPublicExponent();
        byte[] expBytes = stripLeadingZero(exponent.toByteArray());
        ByteBuffer buffer = ByteBuffer.allocate(4 + modulus.length + 4 + expBytes.length)
                .order(ByteOrder.LITTLE_ENDIAN);
        buffer.putInt(modulus.length);
        buffer.put(modulus);
        buffer.putInt(exponent.intValue());
        buffer.put(expBytes);
        return buffer.array();
    }

    private static byte[] stripLeadingZero(byte[] value) {
        if (value.length > 1 && value[0] == 0) {
            byte[] trimmed = new byte[value.length - 1];
            System.arraycopy(value, 1, trimmed, 0, trimmed.length);
            return trimmed;
        }
        return value;
    }

    private void send(int cmd, int arg0, int arg1, byte[] data) throws IOException {
        CRC32 crc = new CRC32();
        crc.update(data, 0, data.length);
        ByteBuffer header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(cmd);
        header.putInt(arg0);
        header.putInt(arg1);
        header.putInt(data.length);
        header.putInt((int) crc.getValue());
        header.putInt(cmd ^ 0xFFFFFFFF);
        out.write(header.array());
        out.write(data);
        out.flush();
    }

    private Packet read() throws IOException {
        byte[] header = new byte[24];
        int read = readFully(header);
        if (read < 24) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        Packet packet = new Packet();
        packet.cmd = buffer.getInt();
        packet.arg0 = buffer.getInt();
        packet.arg1 = buffer.getInt();
        int length = buffer.getInt();
        buffer.getInt(); // crc, not verified
        int magic = buffer.getInt();
        if ((packet.cmd ^ 0xFFFFFFFF) != magic) {
            throw new IOException("bad ADB packet magic");
        }
        if (length < 0 || length > 1024 * 1024) {
            throw new IOException("bad ADB packet length " + length);
        }
        packet.data = new byte[length];
        if (length > 0) {
            readFully(packet.data);
        }
        return packet;
    }

    private int readFully(byte[] target) throws IOException {
        int total = 0;
        while (total < target.length) {
            int count = in.read(target, total, target.length - total);
            if (count < 0) {
                return total;
            }
            total += count;
        }
        return total;
    }

    private static final class Packet {
        int cmd;
        int arg0;
        int arg1;
        byte[] data = new byte[0];
    }
}
