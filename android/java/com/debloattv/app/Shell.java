package com.debloattv.app;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs shell commands with more rights than the app itself has.
 *
 * Two back ends, tried in order:
 *  1. root (su -c) when the box is rooted;
 *  2. the device's own adbd on 127.0.0.1:5555 - the same uid 2000 as `adb shell`, reached without a
 *     cable. That path is enforced local: the socket's source address is bound to 127.0.0.1, no LAN
 *     address is ever dialled, and a failure is remembered for ten minutes. Amazon's Fire OS refuses
 *     ADB connections that start on the device itself (CVE-2024-27350): adbd accepts the TCP
 *     connection and never answers, and the unaccepted sockets can wedge adbd for the PC too. So a
 *     refusal is reported once, precisely, and adbd is left alone instead of being probed again.
 */
public final class Shell {

    /** How long a failed local probe is remembered; re-probing a refused socket is what wedges adbd. */
    private static final long REFUSAL_BACKOFF_MS = 10 * 60 * 1000L;
    private static final int ROOT_TIMEOUT_MS = 4000;
    private static final int PROBE_TIMEOUT_MS = 4000;

    public final boolean root;
    public final boolean adb;
    public final String error;

    private final Adb adbClient;

    private static long refusedAt;
    private static String refusal;

    private Shell(boolean root, boolean adb, Adb client, String error) {
        this.root = root;
        this.adb = adb;
        this.adbClient = client;
        this.error = error;
    }

    public static Shell open(Context context, Adb.Log log, int adbPort) {
        return open(context, log, adbPort, false);
    }

    /**
     * @param force probe even when the local path failed recently (the user pressed Reconnect or
     *              Run); otherwise the cached refusal is returned without touching the network
     */
    public static Shell open(Context context, Adb.Log log, int adbPort, boolean force) {
        android.util.Log.i("DebloatTV", "shell: trying root");
        log.line("Checking root…");

        // 1. root
        try {
            String id = exec(new String[]{"su", "-c", "id"}, ROOT_TIMEOUT_MS);
            if (id != null && id.contains("uid=0")) {
                log.line("Access: root (su)");
                return new Shell(true, false, null, null);
            }
        } catch (Exception ignored) {
        }

        // 1b. a remembered refusal: opening the same dead socket again is what wedges adbd.
        if (force) {
            refusedAt = 0;
            refusal = null;
        } else if (refusedAt != 0
                && System.currentTimeMillis() - refusedAt < REFUSAL_BACKOFF_MS) {
            long seconds = Math.max(1L, (System.currentTimeMillis() - refusedAt) / 1000L);
            log.line("ADB: skipped, local access failed " + seconds + " s ago");
            return new Shell(false, false, null, refusal);
        }

        // 2. the device's own adbd, loopback only
        StringBuilder errors = new StringBuilder();
        boolean silentAdbd = false;
        try {
            Keys keys = Keys.loadOrCreate(context);
            for (String host : candidates()) {
                log.line("Trying ADB on " + host + ":" + adbPort + "…");
                try {
                    Adb client = Adb.open(host, adbPort, keys.privateKey(), keys.publicKey(), log);
                    String probe;
                    try {
                        probe = client.shell("echo debloattv-ready", PROBE_TIMEOUT_MS);
                    } catch (Exception probeFailure) {
                        client.close();
                        throw probeFailure;
                    }
                    if (probe != null && probe.contains("debloattv-ready")) {
                        log.line("Access: adb shell via " + host);
                        return new Shell(false, true, client, null);
                    }
                    client.close();
                    errors.append(host).append(": probe failed; ");
                } catch (Exception e) {
                    String message = e.getMessage() == null ? e.toString() : e.getMessage();
                    log.line("ADB " + host + ": " + message);
                    errors.append(host).append(": ").append(message).append("; ");
                    if (message.contains("sent no ADB packet")) {
                        silentAdbd = true;
                    }
                }
            }
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.toString() : e.getMessage();
            log.line("ADB key: " + message);
            errors.append("key: ").append(message);
        }

        String text = "No privileged access. " + errors;
        if (silentAdbd) {
            refusedAt = System.currentTimeMillis();
            refusal = text
                    + "\nThe TV's adbd accepted the connection and then said nothing. Amazon's Fire OS"
                    + " blocks ADB connections that start on the device itself (CVE-2024-27350), so the"
                    + " app cannot get a shell here; root or a PC's adb is the only path. Not retried for"
                    + " 10 minutes so adbd is left alone.";
            android.util.Log.i("DebloatTV",
                    "shell: local adb refused (device-originated connections blocked)");
            return new Shell(false, false, null, refusal);
        }
        return new Shell(false, false, null, text);
    }

    /**
     * Loopback only. The TV's own LAN address is blocked by the same check and its half-open socket
     * wedges adbd for the PC, so it is deliberately never a candidate.
     */
    private static List<String> candidates() {
        List<String> hosts = new ArrayList<String>();
        hosts.add(Adb.LOCAL_HOST);
        return hosts;
    }

    public boolean available() {
        return root || adb;
    }

    public String run(String command) {
        if (adb) {
            try {
                return adbClient.shell(command, 30000);
            } catch (Exception e) {
                return "error: " + e.getMessage();
            }
        }
        if (root) {
            try {
                String output = exec(new String[]{"su", "-c", command}, 45000);
                return output == null ? "" : output;
            } catch (Exception e) {
                return "error: " + e.getMessage();
            }
        }
        return "error: no shell access";
    }

    public void close() {
        if (adbClient != null) {
            adbClient.close();
        }
    }

    public static String exec(String[] command, long timeoutMs) throws Exception {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        final InputStream input = process.getInputStream();
        final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        Thread reader = new Thread(new Runnable() {
            @Override
            public void run() {
                byte[] chunk = new byte[4096];
                try {
                    int count;
                    while ((count = input.read(chunk)) > 0) {
                        buffer.write(chunk, 0, count);
                    }
                } catch (Exception ignored) {
                }
            }
        });
        reader.setDaemon(true);
        reader.start();

        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            try {
                process.exitValue();
                break;
            } catch (IllegalThreadStateException running) {
                Thread.sleep(50);
            }
        }
        try {
            process.destroy();
        } catch (Exception ignored) {
        }
        reader.join(500);
        return buffer.toString("UTF-8");
    }
}
