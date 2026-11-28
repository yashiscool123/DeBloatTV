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
 *  2. the device's own adbd - the same uid 2000 as `adb shell`, after the user accepts the
 *     "Allow USB debugging?" prompt once. Some Fire OS builds refuse a 127.0.0.1 peer, so the
 *     device's own Wi-Fi address is tried as well.
 */
public final class Shell {

    public final boolean root;
    public final boolean adb;
    public final String error;

    private final Adb adbClient;

    private Shell(boolean root, boolean adb, Adb client, String error) {
        this.root = root;
        this.adb = adb;
        this.adbClient = client;
        this.error = error;
    }

    public static Shell open(Context context, Adb.Log log, int adbPort) {
        return open(context, log, adbPort, false);
    }

    public static Shell open(Context context, Adb.Log log, int adbPort, boolean loopbackOnly) {
        android.util.Log.i("DebloatTV", "shell: trying root");
        log.line("Checking root…");

        // 1. root
        try {
            String id = exec(new String[]{"su", "-c", "id"}, 4000);
            if (id != null && id.contains("uid=0")) {
                log.line("Access: root (su)");
                return new Shell(true, false, null, null);
            }
        } catch (Exception ignored) {
        }

        // 2. the device's own adbd
        StringBuilder errors = new StringBuilder();
        try {
            Keys keys = Keys.loadOrCreate(context);
            for (String host : candidates()) {
                log.line("Trying ADB on " + host + ":" + adbPort + "…");
                try {
                    Adb client = Adb.open(host, adbPort, keys.privateKey(), keys.publicKey(), log);
                    String probe = client.shell("echo debloattv-ready", 12000);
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
                }
            }
        } catch (Exception e) {
            errors.append("key: ").append(e.getMessage());
        }

        return new Shell(false, false, null,
                "No privileged access. " + (errors.length() == 0 ? "" : errors.toString()));
    }

    /**
     * Loopback only. A Fire OS 5 adbd never accepts a connection that comes from the device itself
     * (it stays unaccepted and piles up in the listen queue, which then wedges adbd for the PC too),
     * so the device's own LAN address is deliberately not tried.
     */
    private static List<String> candidates() {
        List<String> hosts = new ArrayList<String>();
        hosts.add("127.0.0.1");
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
