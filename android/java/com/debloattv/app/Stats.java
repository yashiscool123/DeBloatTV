package com.debloattv.app;

import android.app.ActivityManager;
import android.content.Context;
import android.net.TrafficStats;
import android.os.StatFs;

import java.io.BufferedReader;
import java.io.FileReader;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Small, dependency-free device readings for the home screen widgets. Everything is read from the
 * public APIs or /proc, so no permission beyond none is needed.
 */
public final class Stats {

    private static long lastCpuTotal = -1;
    private static long lastCpuIdle = -1;
    private static long lastRx = -1;
    private static long lastTx = -1;
    private static long lastSampleAt = 0;

    private Stats() {
    }

    /** IPv4 address of the active Wi-Fi/Ethernet interface, or "" when there is none. */
    public static String ipAddress() {
        try {
            List<NetworkInterface> interfaces = Collections.list(NetworkInterface.getNetworkInterfaces());
            for (NetworkInterface network : interfaces) {
                if (!network.isUp() || network.isLoopback()) {
                    continue;
                }
                for (InetAddress address : Collections.list(network.getInetAddresses())) {
                    if (!address.isLoopbackAddress() && address.getHostAddress().indexOf(':') < 0) {
                        return address.getHostAddress();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    /** "412 MB free of 895 MB (46%)". */
    public static String memory(Context context) {
        try {
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            manager.getMemoryInfo(info);
            long total = info.totalMem;
            long free = info.availMem;
            return Ui.bytes(free) + " free of " + Ui.bytes(total)
                    + (total > 0 ? String.format(Locale.US, " (%.0f%%)", free * 100.0 / total) : "");
        } catch (Throwable problem) {
            return "unavailable";
        }
    }

    /** "4.2 GB free of 5.6 GB". */
    public static String storage() {
        try {
            StatFs stat = new StatFs(android.os.Environment.getDataDirectory().getAbsolutePath());
            return Ui.bytes(stat.getAvailableBytes()) + " free of " + Ui.bytes(stat.getTotalBytes());
        } catch (Throwable problem) {
            return "unavailable";
        }
    }

    /** CPU busy percentage since the previous call; 0 until two samples exist. */
    public static int cpuPercent() {
        long total = 0;
        long idle = 0;
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new FileReader("/proc/stat"));
            String line = reader.readLine();
            if (line != null && line.startsWith("cpu")) {
                String[] parts = line.trim().split("\\s+");
                for (int i = 1; i < parts.length && i <= 8; i++) {
                    long value = Long.parseLong(parts[i]);
                    total += value;
                    if (i == 4 || i == 5) {
                        idle += value;
                    }
                }
            }
        } catch (Throwable ignored) {
            return 0;
        } finally {
            close(reader);
        }
        if (total == 0) {
            return 0;
        }
        int percent = 0;
        if (lastCpuTotal > 0 && total > lastCpuTotal) {
            long totalDelta = total - lastCpuTotal;
            long idleDelta = idle - lastCpuIdle;
            percent = (int) Math.round((totalDelta - idleDelta) * 100.0 / totalDelta);
            if (percent < 0) {
                percent = 0;
            }
            if (percent > 100) {
                percent = 100;
            }
        }
        lastCpuTotal = total;
        lastCpuIdle = idle;
        return percent;
    }

    /** Total traffic since boot, e.g. "1.2 GB in · 340 MB out". */
    public static String networkTotals() {
        long rx = TrafficStats.getTotalRxBytes();
        long tx = TrafficStats.getTotalTxBytes();
        if (rx < 0 || tx < 0) {
            return "unavailable";
        }
        return Ui.bytes(rx) + " in · " + Ui.bytes(tx) + " out";
    }

    /** Current throughput in bytes per second, measured between calls. */
    public static String bandwidth() {
        long rx = TrafficStats.getTotalRxBytes();
        long tx = TrafficStats.getTotalTxBytes();
        long now = System.currentTimeMillis();
        if (rx < 0 || tx < 0) {
            return "unavailable";
        }
        String rate = "—";
        if (lastSampleAt > 0 && now > lastSampleAt) {
            long seconds = Math.max(1, (now - lastSampleAt) / 1000);
            long down = Math.max(0, rx - lastRx) / seconds;
            long up = Math.max(0, tx - lastTx) / seconds;
            rate = Ui.bytes(down) + "/s ↓  " + Ui.bytes(up) + "/s ↑";
        }
        lastRx = rx;
        lastTx = tx;
        lastSampleAt = now;
        return rate;
    }

    private static void close(BufferedReader reader) {
        if (reader != null) {
            try {
                reader.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
