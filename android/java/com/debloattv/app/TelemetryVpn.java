package com.debloattv.app;

import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Real telemetry blocking without root: a local VpnService that captures DNS only (the tunnel has
 * a single /32 route to its own resolver address) and answers the blocklisted names with NXDOMAIN.
 * Everything else is forwarded to a public resolver, so normal traffic is untouched.
 */
public class TelemetryVpn extends VpnService implements Runnable {

    public static final String ACTION_START = "com.debloattv.app.vpn.START";
    public static final String ACTION_STOP = "com.debloattv.app.vpn.STOP";
    public static final String ACTION_RELOAD = "com.debloattv.app.vpn.RELOAD";

    private static final String TAG = "DebloatTV";
    private static final String TUN_ADDRESS = "10.7.7.1";
    private static final String UPSTREAM = "1.1.1.1";
    private static final int UPSTREAM_PORT = 53;

    public static volatile boolean running;
    public static volatile String lastError;
    public static volatile String lastBlocked = "";
    public static final AtomicInteger blocked = new AtomicInteger();
    public static final AtomicInteger forwarded = new AtomicInteger();

    private static final String CHANNEL = "blocking";
    private static final int NOTIFICATION_ID = 41;

    private static final long RETRY_MS = 5000L;

    private final android.os.Handler handler = new android.os.Handler();
    private int retriesLeft = 3;

    /** Another VPN (Blokada, a commercial client) can take the single slot after we establish. */
    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (tunnel == null) {
                return;
            }
            if (!new Store(TelemetryVpn.this).blockingDesired()) {
                return;
            }
            if (TelemetryVpn.isActive(TelemetryVpn.this)) {
                handler.postDelayed(this, 30000L);
                return;
            }
            Log.i(TAG, "vpn: another VPN took the tunnel; resetting and retrying");
            lastError = "another VPN took the tunnel";
            shutdown();
            stopSelf();
            BootReceiver.retryBlocking(TelemetryVpn.this, 30000L);
        }
    };

    /** Snapshot of the domains for the current user choice; rebuilt whenever the tunnel opens. */
    private volatile Set<String> blocklist = Blocklist.telemetry();

    private ParcelFileDescriptor tunnel;
    private DatagramSocket upstream;
    private FileInputStream input;
    private FileOutputStream output;
    private Thread worker;

    public static boolean isRunning() {
        return running;
    }

    /**
     * True only when Android actually lists a VPN network. Fire OS can hand back a tunnel
     * descriptor at boot without attaching the VPN, so this is what the UI and the retries trust.
     */
    public static boolean isActive(Context context) {
        try {
            android.net.ConnectivityManager manager =
                    (android.net.ConnectivityManager) context.getSystemService(CONNECTIVITY_SERVICE);
            for (android.net.Network network : manager.getAllNetworks()) {
                android.net.NetworkCapabilities caps = manager.getNetworkCapabilities(network);
                if (caps != null && caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static void start(Context context) {
        Intent intent = new Intent(context, TelemetryVpn.class);
        intent.setAction(ACTION_START);
        context.startService(intent);
    }

    public static void stop(Context context) {
        Intent intent = new Intent(context, TelemetryVpn.class);
        intent.setAction(ACTION_STOP);
        context.startService(intent);
    }

    /** Applies a changed blocklist (for example "block ads in apps" switched off) in place. */
    public static void reload(Context context) {
        Intent intent = new Intent(context, TelemetryVpn.class);
        intent.setAction(ACTION_RELOAD);
        context.startService(intent);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            shutdown();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_RELOAD.equals(intent.getAction())) {
            // Same service, new domain list: drop the tunnel and re-open so the change is immediate.
            shutdown();
            retriesLeft = 3;
            open();
            return START_STICKY;
        }
        retriesLeft = 3;
        open();
        return START_STICKY;
    }

    @Override
    public void onRevoke() {
        shutdown();
        stopSelf();
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        shutdown();
        super.onDestroy();
    }

    private void open() {
        if (tunnel != null) {
            return;
        }
        try {
            Store store = new Store(this);
            boolean blockAds = store.blockInAppAds();
            blocklist = Blocklist.active(blockAds, store.allowedDomains());
            Log.i(TAG, "vpn: " + blocklist.size() + " domains active (in-app ads "
                    + (blockAds ? "on" : "off") + ", allowed by user "
                    + store.allowedDomains().size() + ")");

            Builder builder = new Builder();
            builder.setSession("DebloatTV telemetry blocker");
            builder.addAddress(TUN_ADDRESS, 32);
            builder.addDnsServer(TUN_ADDRESS);
            builder.addRoute(TUN_ADDRESS, 32);
            // A VPN without a default route is never the resolver, so instead route the physical
            // network's own DNS servers into the tunnel: queries arrive here, everything else stays
            // on the normal path.
            for (String resolver : systemResolvers()) {
                try {
                    builder.addRoute(resolver, 32);
                    Log.i(TAG, "vpn: capturing dns server " + resolver);
                } catch (Throwable ignored) {
                }
            }
            builder.setBlocking(true);
            try {
                builder.addDisallowedApplication(getPackageName());
            } catch (Exception ignored) {
            }
            tunnel = builder.establish();
            if (tunnel == null) {
                lastError = "the VPN slot is taken (another VPN app is running)";
                boolean consent = VpnService.prepare(this) == null;
                Log.i(TAG, "vpn: establish returned null; vpn consent " + (consent ? "present" : "missing")
                        + "; attempts left " + retriesLeft);
                running = false;
                if (retriesLeft > 0 && consent) {
                    retriesLeft--;
                    shutdown();
                    stopSelf();
                    BootReceiver.retryBlocking(this, RETRY_MS);
                    return;
                }
                stopSelf();
                return;
            }

            upstream = new DatagramSocket();
            protect(upstream);
            upstream.setSoTimeout(2500);

            input = new FileInputStream(tunnel.getFileDescriptor());
            output = new FileOutputStream(tunnel.getFileDescriptor());
            running = true;
            lastError = null;
            foreground();
            worker = new Thread(this, "dtv-dns");
            worker.setDaemon(true);
            worker.start();
            Log.i(TAG, "vpn: tunnel up, dns sinkhole active");
            verifyAttached();
            handler.postDelayed(watchdog, 15000L);
        } catch (Throwable problem) {
            lastError = problem.getClass().getSimpleName() + ": " + problem.getMessage();
            Log.e(TAG, "vpn: failed to start: " + lastError);
            running = false;
            shutdown();
            stopSelf();
        }
    }

    /** A boot-time tunnel can be detached by the firmware; reset and retry instead of pretending. */
    private void verifyAttached() {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (isActive(TelemetryVpn.this)) {
                    return;
                }
                Log.i(TAG, "vpn: tunnel descriptor but no VPN network; resetting for a fresh attempt");
                lastError = "the firmware attached no VPN network";
                shutdown();
                stopSelf();
                BootReceiver.retryBlocking(TelemetryVpn.this, 15000L);
            }
        }, 3000L);
    }

    /** Keeps the tunnel alive when the launcher reclaims memory. */
    private void foreground() {
        try {
            android.app.Notification.Builder builder;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationManager manager =
                        (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                android.app.NotificationChannel channel = new android.app.NotificationChannel(
                        CHANNEL, "Telemetry blocking", android.app.NotificationManager.IMPORTANCE_LOW);
                channel.setShowBadge(false);
                manager.createNotificationChannel(channel);
                builder = new android.app.Notification.Builder(this, CHANNEL);
            } else {
                builder = new android.app.Notification.Builder(this);
            }
            builder.setContentTitle("DebloatTV")
                    .setContentText("Telemetry blocking is on")
                    .setSmallIcon(R.drawable.ic_stat_block)
                    .setOngoing(true);
            startForeground(NOTIFICATION_ID, builder.build());
        } catch (Throwable ignored) {
        }
    }

    private void shutdown() {
        handler.removeCallbacksAndMessages(null);
        running = false;
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        Thread thread = worker;
        worker = null;
        if (thread != null) {
            thread.interrupt();
        }
        closeQuietly(input);
        closeQuietly(output);
        input = null;
        output = null;
        if (upstream != null) {
            upstream.close();
            upstream = null;
        }
        if (tunnel != null) {
            try {
                tunnel.close();
            } catch (Exception ignored) {
            }
            tunnel = null;
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void run() {
        byte[] packet = new byte[32768];
        while (running) {
            int length;
            try {
                length = input.read(packet);
            } catch (Throwable end) {
                break;
            }
            if (length <= 0) {
                break;
            }
            try {
                handle(packet, length);
            } catch (Throwable ignored) {
            }
        }
        running = false;
    }

    private void handle(byte[] packet, int length) throws Exception {
        if (length < 28 || ((packet[0] & 0xF0) >>> 4) != 4) {
            return;
        }
        int headerLength = (packet[0] & 0x0F) * 4;
        if (headerLength < 20 || length < headerLength + 8) {
            return;
        }
        if ((packet[9] & 0xFF) != 17) { // UDP only
            return;
        }
        int totalLength = ((packet[2] & 0xFF) << 8) | (packet[3] & 0xFF);
        if (totalLength > length) {
            totalLength = length;
        }
        int sourcePort = ((packet[headerLength] & 0xFF) << 8) | (packet[headerLength + 1] & 0xFF);
        int destinationPort = ((packet[headerLength + 2] & 0xFF) << 8) | (packet[headerLength + 3] & 0xFF);
        if (destinationPort != 53) {
            return;
        }
        int udpLength = ((packet[headerLength + 4] & 0xFF) << 8) | (packet[headerLength + 5] & 0xFF);
        int dnsOffset = headerLength + 8;
        int dnsLength = Math.min(udpLength - 8, totalLength - dnsOffset);
        if (dnsLength < 12) {
            return;
        }

        String name = readName(packet, dnsOffset, dnsLength);
        byte[] reply;
        if (name != null && Blocklist.matches(blocklist, name)) {
            reply = errorResponse(packet, dnsOffset, dnsLength, 3); // NXDOMAIN
            blocked.incrementAndGet();
            lastBlocked = name;
            Log.i(TAG, "vpn: blocked " + name);
        } else {
            reply = forward(packet, dnsOffset, dnsLength);
            if (reply == null) {
                reply = errorResponse(packet, dnsOffset, dnsLength, 2); // SERVFAIL
            } else {
                forwarded.incrementAndGet();
            }
        }
        if (reply != null) {
            write(packet, headerLength, sourcePort, reply);
        }
    }

    /** IPv4 DNS servers of the physical networks, so their queries can be routed into the tunnel. */
    private java.util.List<String> systemResolvers() {
        java.util.List<String> resolvers = new java.util.ArrayList<String>();
        try {
            android.net.ConnectivityManager manager =
                    (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            for (android.net.Network network : manager.getAllNetworks()) {
                android.net.LinkProperties properties = manager.getLinkProperties(network);
                if (properties == null) {
                    continue;
                }
                for (java.net.InetAddress address : properties.getDnsServers()) {
                    if (address instanceof java.net.Inet4Address && !address.isLoopbackAddress()
                            && !address.getHostAddress().equals(TUN_ADDRESS)
                            && !resolvers.contains(address.getHostAddress())) {
                        resolvers.add(address.getHostAddress());
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (resolvers.isEmpty()) {
            resolvers.add("1.1.1.1");
            resolvers.add("8.8.8.8");
        }
        return resolvers;
    }

    private byte[] forward(byte[] packet, int offset, int length) {
        try {
            byte[] query = Arrays.copyOfRange(packet, offset, offset + length);
            DatagramPacket request = new DatagramPacket(query, query.length,
                    InetAddress.getByName(UPSTREAM), UPSTREAM_PORT);
            upstream.send(request);
            byte[] buffer = new byte[4096];
            DatagramPacket response = new DatagramPacket(buffer, buffer.length);
            upstream.receive(response);
            return Arrays.copyOf(buffer, response.getLength());
        } catch (Throwable failed) {
            return null;
        }
    }

    /** Reads the QNAME of a query; null when it is malformed or compressed (queries never are). */
    private static String readName(byte[] packet, int offset, int length) {
        int position = offset + 12;
        int end = offset + length;
        StringBuilder name = new StringBuilder();
        int guard = 0;
        while (position < end && guard++ < 128) {
            int labelLength = packet[position] & 0xFF;
            if (labelLength == 0) {
                return name.length() == 0 ? null : name.toString();
            }
            if ((labelLength & 0xC0) != 0 || position + 1 + labelLength > end) {
                return null;
            }
            if (name.length() > 0) {
                name.append('.');
            }
            name.append(new String(packet, position + 1, labelLength, java.nio.charset.Charset.forName("US-ASCII")));
            position += labelLength + 1;
        }
        return null;
    }

    /** Copies the query header and question, then sets the rcode. */
    private static byte[] errorResponse(byte[] packet, int offset, int length, int rcode) {
        int end = questionEnd(packet, offset, length);
        if (end < 0) {
            return null;
        }
        byte[] reply = Arrays.copyOfRange(packet, offset, offset + end);
        reply[2] = (byte) (0x80 | (packet[offset + 2] & 0x01)); // QR, keep RD
        reply[3] = (byte) (0x80 | (rcode & 0x0F));               // RA + rcode
        reply[6] = 0;
        reply[7] = 1; // QDCOUNT
        reply[8] = 0;
        reply[9] = 0; // ANCOUNT
        reply[10] = 0;
        reply[11] = 0; // NSCOUNT / ARCOUNT
        return reply;
    }

    private static int questionEnd(byte[] packet, int offset, int length) {
        int position = offset + 12;
        int end = offset + length;
        while (position < end) {
            int labelLength = packet[position] & 0xFF;
            if (labelLength == 0) {
                position++;
                break;
            }
            if ((labelLength & 0xC0) != 0) {
                return -1;
            }
            position += labelLength + 1;
        }
        position += 4; // qtype + qclass
        if (position > end) {
            return -1;
        }
        return position - offset;
    }

    /** Wraps a DNS payload in an IPv4/UDP packet addressed back to the querying app. */
    private void write(byte[] packet, int headerLength, int destinationPort, byte[] payload)
            throws Exception {
        int total = 20 + 8 + payload.length;
        byte[] out = new byte[total];
        out[0] = 0x45;
        out[1] = 0;
        out[2] = (byte) (total >> 8);
        out[3] = (byte) total;
        out[8] = 64;
        out[9] = 17;
        System.arraycopy(packet, 16, out, 12, 4); // source = original destination
        System.arraycopy(packet, 12, out, 16, 4); // destination = original source
        int sum = 0;
        for (int i = 0; i < 20; i += 2) {
            sum += ((out[i] & 0xFF) << 8) | (out[i + 1] & 0xFF);
        }
        while ((sum >> 16) != 0) {
            sum = (sum & 0xFFFF) + (sum >> 16);
        }
        int checksum = (~sum) & 0xFFFF;
        out[10] = (byte) (checksum >> 8);
        out[11] = (byte) checksum;

        int udp = 20;
        out[udp] = 0;
        out[udp + 1] = 53;
        out[udp + 2] = (byte) (destinationPort >> 8);
        out[udp + 3] = (byte) destinationPort;
        int udpLength = 8 + payload.length;
        out[udp + 4] = (byte) (udpLength >> 8);
        out[udp + 5] = (byte) udpLength;
        out[udp + 6] = 0; // UDP checksum 0 is legal for IPv4
        out[udp + 7] = 0;
        System.arraycopy(payload, 0, out, 28, payload.length);

        output.write(out);
    }
}
