package com.debloattv.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.VpnService;
import android.os.Environment;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * What the app needs before its features can do anything. The landing screen shows this on load
 * and says what to fix, instead of letting a feature fail silently.
 */
public final class Prerequisites {

    public static final class Check {
        public final String label;
        public final boolean ok;
        public final String detail;

        Check(String label, boolean ok, String detail) {
            this.label = label;
            this.ok = ok;
            this.detail = detail;
        }
    }

    private Prerequisites() {
    }

    public static List<Check> all(Context context, Shell shell) {
        List<Check> checks = new ArrayList<Check>();
        checks.add(network(context));
        checks.add(shell(shell));
        checks.add(vpn(context));
        checks.add(storage(context));
        checks.add(packageControl());
        return checks;
    }

    private static Check network(Context context) {
        try {
            ConnectivityManager manager =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo info = manager.getActiveNetworkInfo();
            boolean online = info != null && info.isConnected();
            return new Check("Network", online,
                    online ? "connected over " + info.getTypeName()
                            : "connect the TV to Wi-Fi: weather, online wallpapers and DNS checks need it");
        } catch (Throwable problem) {
            return new Check("Network", false, "could not read connectivity: " + problem);
        }
    }

    private static Check shell(Shell shell) {
        if (shell != null && shell.root) {
            return new Check("Shell access", true, "root shell available");
        }
        if (shell != null && shell.adb) {
            return new Check("Shell access", true, "adb shell on this device");
        }
        String detail = shell == null || shell.error == null
                ? "not connected yet: open Debloat & telemetry and press Reconnect"
                : shell.error;
        return new Check("Shell access", false, detail);
    }

    private static Check vpn(Context context) {
        if (TelemetryVpn.isActive(context)) {
            return new Check("Telemetry sinkhole", true, "running");
        }
        try {
            boolean consent = VpnService.prepare(context) == null;
            boolean wanted = new Store(context).blockingDesired();
            if (consent) {
                return new Check("Telemetry sinkhole", wanted,
                        wanted ? "set to run, waiting for the VPN slot"
                                : "off: turn it on in Debloat & telemetry when you want it");
            }
            return new Check("Telemetry sinkhole", false,
                    "Android VPN permission is not granted yet; Debloat asks for it when you start blocking");
        } catch (Throwable problem) {
            return new Check("Telemetry sinkhole", false, "VPN state unavailable: " + problem);
        }
    }

    private static Check storage(Context context) {
        try {
            File cache = Wallpapers.cacheDir(context);
            boolean granted = Wallpapers.storageGranted(context);
            String where = cache == null ? "unavailable" : cache.getAbsolutePath();
            if (granted) {
                return new Check("Wallpaper storage", true, "app storage: " + where);
            }
            return new Check("Wallpaper storage", false,
                    "app storage: " + where + ". " + Wallpapers.storageProblem(context));
        } catch (Throwable problem) {
            return new Check("Wallpaper storage", false, "unavailable: " + problem);
        }
    }

    private static Check packageControl() {
        if (Capabilities.packageControlUnavailable()) {
            return new Check("Package disabling", false,
                    "this firmware refuses it (Fire OS 5); the DNS sinkhole is the working path");
        }
        return new Check("Package disabling", true, "allowed on this firmware");
    }
}
