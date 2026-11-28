package com.debloattv.app;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.zip.CRC32;

/**
 * Small ADB client. The app connects to its own device's adbd on 127.0.0.1:5555 and gets the
 * same rights as `adb shell` (uid 2000), which is the only way a normal app can run pm/settings
 * commands without root. The first connection shows "Allow USB debugging?" on the TV; the key is
 * then remembered by the device.
 */
public final class Adb {

    public interface Log {
        void line(String text);
    }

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
        Socket socket = new Socket();
        android.util.Log.i(TAG, "adb: connecting to " + host + ":" + port);
        log.line("ADB: connecting to " + host + ":" + port);
        socket.connect(new InetSocketAddress(host, port), 2500);
        android.util.Log.i(TAG, "adb: tcp connected");
        log.line("ADB: tcp connected");
        socket.setTcpNoDelay(true);
        socket.setSoTimeout(6000);
        Adb client = new Adb(socket);
        client.handshake(host, privateKey, publicKey, log);
        return client;
    }

    private void handshake(String host, PrivateKey privateKey, RSAPublicKey publicKey, Log log)
            throws Exception {
        send(A_CNXN, 0x01000000, 4096, "host::\0".getBytes("UTF-8"));
        boolean sentSignature = false;
        long deadline = System.currentTimeMillis() + 8000L;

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
                if (packet.arg0 == 1 && !sentSignature) {
                    Signature signer = Signature.getInstance("SHA1withRSA");
                    signer.initSign(privateKey);
                    signer.update(packet.data);
                    send(A_AUTH, 2, 0, signer.sign());
                    sentSignature = true;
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
        throw new IOException("timed out waiting for authorization");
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
