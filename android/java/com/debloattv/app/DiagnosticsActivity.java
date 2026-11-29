package com.debloattv.app;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.debloattv.app.Catalog.Item;

import java.io.File;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One screen that answers "is the cleanup actually in place?": the telemetry sinkhole, shell access,
 * real DNS answers for the domains that matter, storage, memory and which catalog packages are
 * installed.
 */
public class DiagnosticsActivity extends Activity {

    private static final String[] PROBES = {
            "metrics.amazon.com",
            "device-metrics-us.amazon.com",
            "fls-na.amazon.com",
            "aax-us-east.amazon-adsystem.com",
            "www.amazon.com"
    };

    private TextView summary;
    private TextView log;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = Ui.screen(this, "Diagnostics",
                "Live checks against this exact device. Nothing here changes a setting.");

        summary = Ui.text(this, root, "", Ui.TEXT, 13);
        final TextView devices = Ui.text(this, root, "", Ui.MUTED, 12);

        Ui.section(this, root, "Telemetry blocking");
        final TextView blocking = Ui.text(this, root, "", Ui.TEXT, 13);

        Ui.section(this, root, "DNS resolution");
        Ui.text(this, root,
                "With blocking on, the Amazon telemetry domains answer \"unknown host\" while a normal "
                        + "site still resolves. That is the proof the sinkhole is answering, not just "
                        + "that Wi-Fi is down.",
                Ui.MUTED, 12);

        LinearLayout buttons = Ui.row(this, root);
        Ui.button(this, buttons, "Run DNS checks", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runDnsChecks();
            }
        });
        Ui.button(this, buttons, "Refresh status", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                fill(devices, blocking);
            }
        });

        Ui.section(this, root, "Storage");
        final TextView storage = Ui.text(this, root, "", Ui.TEXT, 13);

        Ui.section(this, root, "Memory");
        final TextView memory = Ui.text(this, root, "", Ui.TEXT, 13);

        Ui.section(this, root, "Catalog packages on this device");
        final TextView installed = Ui.text(this, root, "", Ui.MUTED, 12);

        Ui.section(this, root, "Apps that may not run here");
        Ui.text(this, root,
                "Read from each app's own APK. A newer target Android is a warning, not a verdict — "
                        + "but it is why File Manager Plus dies at launch here with NoSuchMethodError. "
                        + "Native code for another CPU always fails (UnsatisfiedLinkError). Neither "
                        + "is a storage problem.",
                Ui.MUTED, 12);
        final TextView compat = Ui.text(this, root, "Scanning installed apps…", Ui.TEXT, 13);

        log = Ui.log(this, root);
        log.setText("Press Run DNS checks to test resolution.");

        fill(devices, blocking);
        storage.setText(storageText());
        memory.setText(memoryText());

        new Thread(new Runnable() {
            @Override
            public void run() {
                final String text = installedText();
                final String problems = incompatibleText();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        installed.setText(text);
                        compat.setText(problems);
                    }
                });
            }
        }).start();
    }

    private void fill(TextView devices, TextView blocking) {
        devices.setText(android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                + "  ·  Android " + android.os.Build.VERSION.RELEASE
                + " (SDK " + android.os.Build.VERSION.SDK_INT + ")\n"
                + Capabilities.platformLine());
        boolean on = TelemetryVpn.isActive(this);
        boolean desired = new Store(this).blockingDesired();
        boolean ads = new Store(this).blockInAppAds();
        blocking.setText(on
                ? "Active · " + TelemetryVpn.blocked.get() + " lookups answered NXDOMAIN since boot\n"
                + Blocklist.activeCount(ads, new Store(this).allowedDomains())
                + " domains active (telemetry "
                + Blocklist.telemetryCount() + " + in-app ads "
                + (ads ? Blocklist.adsCount() : 0) + ")\n"
                + "Foreground service, restarts after boot."
                : "Off right now · " + (desired
                ? "set to start again after a reboot"
                : "set to stay off after a reboot"));
        summary.setText(ShellState.text());
    }

    private String storageText() {
        StringBuilder text = new StringBuilder();
        text.append("Internal data: ").append(describe(Environment.getDataDirectory())).append('\n');
        File external = Environment.getExternalStorageDirectory();
        text.append("Shared storage: ").append(external.getAbsolutePath()).append('\n')
                .append("  ").append(describe(external)).append('\n')
                .append("  ").append(storageProbe(external));
        return text.toString();
    }

    /**
     * A free-space figure says nothing about whether the mount is usable. Writing and removing one
     * small file is the cheapest honest check: a broken FUSE mount, a read-only remount or a wrong
     * ownership shows up here as an error instead of as a file manager that "cannot open storage".
     */
    private String storageProbe(File external) {
        if (!external.canRead()) {
            return "Mount check: cannot read this path.";
        }
        File probe = new File(external, "DebloatTV/.probe");
        try {
            File folder = probe.getParentFile();
            if (folder != null && !folder.exists() && !folder.mkdirs()) {
                return "Mount check: cannot create " + folder.getName() + "/ on shared storage.";
            }
            java.io.FileOutputStream out = new java.io.FileOutputStream(probe);
            try {
                out.write('o');
            } finally {
                out.close();
            }
            boolean removed = probe.delete();
            return removed
                    ? "Mount check: readable, writable, removable."
                    : "Mount check: write left a file that could not be removed (" + probe.getName() + ").";
        } catch (Throwable problem) {
            return "Mount check: read-only or refused — " + problem.getClass().getSimpleName()
                    + (problem.getMessage() == null ? "" : ": " + problem.getMessage());
        }
    }

    /**
     * Installed third-party apps this firmware cannot actually run, with the reason. Read-only: it
     * never disables or uninstalls anything.
     */
    private String incompatibleText() {
        PackageManager pm = getPackageManager();
        int deviceSdk = android.os.Build.VERSION.SDK_INT;
        String[] deviceAbis = android.os.Build.SUPPORTED_ABIS;
        List<String> findings = new ArrayList<String>();
        int checked = 0;
        List<PackageInfo> packages;
        try {
            packages = pm.getInstalledPackages(0);
        } catch (Throwable problem) {
            return "Could not list installed packages: " + problem.getMessage();
        }
        for (PackageInfo info : packages) {
            if (info == null || info.applicationInfo == null) {
                continue;
            }
            if ((info.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) {
                continue;
            }
            if (getPackageName().equals(info.packageName)) {
                continue;
            }
            checked++;
            int target = info.applicationInfo.targetSdkVersion;
            // Only open the APK when the cheap check passed: unzipping every package is wasteful.
            String[] apkAbis = target > deviceSdk ? null : AppCompat.apkAbis(info.applicationInfo.sourceDir);
            String reason = AppCompat.reason(target, deviceSdk, apkAbis, deviceAbis);
            if (reason == null) {
                continue;
            }
            String label;
            try {
                label = String.valueOf(pm.getApplicationLabel(info.applicationInfo));
            } catch (Throwable unnamed) {
                label = info.packageName;
            }
            findings.add(label + "  (" + info.packageName + ")\n  " + reason);
        }
        Collections.sort(findings);
        if (findings.isEmpty()) {
            return checked == 0
                    ? "No third-party apps installed."
                    : "All " + checked + " installed third-party apps are built for this Android version.";
        }
        StringBuilder text = new StringBuilder();
        text.append(findings.size()).append(" of ").append(checked)
                .append(" installed third-party apps are not built for this Android version:\n\n");
        for (String finding : findings) {
            text.append(finding).append("\n\n");
        }
        text.append("Nothing was changed and nothing was removed. An app that keeps closing is "
                + "one of these: use a build made for Android 5.1, or a different app.");
        return text.toString();
    }


    private String describe(java.io.File path) {
        try {
            StatFs stat = new StatFs(path.getAbsolutePath());
            long free = stat.getAvailableBytes();
            long total = stat.getTotalBytes();
            return Ui.bytes(free) + " free of " + Ui.bytes(total)
                    + String.format(java.util.Locale.US, "  (%.0f%% used)",
                    total == 0 ? 0 : (total - free) * 100.0 / total);
        } catch (Throwable problem) {
            return "unavailable: " + problem.getMessage();
        }
    }

    private String memoryText() {
        try {
            android.app.ActivityManager manager =
                    (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo info = new android.app.ActivityManager.MemoryInfo();
            manager.getMemoryInfo(info);
            return Ui.bytes(info.availMem) + " available of " + Ui.bytes(info.totalMem)
                    + (info.lowMemory ? "\nThe system reports low memory." : "");
        } catch (Throwable problem) {
            return "unavailable: " + problem.getMessage();
        }
    }

    private String installedText() {
        PackageManager pm = getPackageManager();
        List<Item> items = new ArrayList<Item>();
        items.addAll(Catalog.telemetry());
        items.addAll(Catalog.adsAndRecommendations());
        items.addAll(Catalog.optional());
        StringBuilder text = new StringBuilder();
        for (Item item : items) {
            boolean present;
            try {
                PackageInfo info = pm.getPackageInfo(item.pkg, 0);
                present = info != null;
            } catch (Throwable missing) {
                present = false;
            }
            text.append(present ? "installed  " : "absent     ").append(item.pkg).append('\n');
        }
        return text.toString();
    }

    private void runDnsChecks() {
        log.setText("Testing " + PROBES.length + " names…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                StringBuilder text = new StringBuilder();
                for (String domain : PROBES) {
                    long started = System.currentTimeMillis();
                    String answer;
                    try {
                        InetAddress address = InetAddress.getByName(domain);
                        answer = "resolved  " + address.getHostAddress();
                    } catch (Throwable problem) {
                        answer = "blocked   " + problem.getClass().getSimpleName();
                    }
                    text.append(domain).append('\n')
                            .append("  ").append(answer).append("  (")
                            .append(System.currentTimeMillis() - started).append(" ms)\n");
                }
                text.append('\n');
                text.append(TelemetryVpn.isActive(DiagnosticsActivity.this)
                        ? "Blocking is on: telemetry names should read \"blocked\" and www.amazon.com should resolve."
                        : "Blocking is off: every name resolving is expected. Turn blocking on to compare.");
                final String result = text.toString();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        log.setText(result);
                    }
                });
            }
        }).start();
    }

    /** Shell availability without blocking the UI thread longer than needed. */
    private static final class ShellState {
        static String text() {
            Shell shell = Access.shell;
            if (shell == null) {
                return "Shell access: not connected yet. Open Debloat & telemetry to connect.";
            }
            if (shell.root) {
                return "Shell access: root.";
            }
            if (shell.adb) {
                return "Shell access: adb shell on this device.";
            }
            return "Shell access: none" + (shell.error == null ? "." : " — " + shell.error);
        }
    }
}
