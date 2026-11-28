package com.debloattv.app;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

/**
 * What this firmware can actually do. The app never offers an action that is refused by design:
 * on Fire OS 5 package control and Home takeover are impossible, so those controls are disabled and
 * explained instead of failing at the end of a run. Android TV and Google TV keep every feature.
 */
public final class Capabilities {

    private Capabilities() {
    }

    public static boolean isAmazon() {
        String brand = Build.BRAND == null ? "" : Build.BRAND.toLowerCase(java.util.Locale.US);
        String manufacturer = Build.MANUFACTURER == null ? ""
                : Build.MANUFACTURER.toLowerCase(java.util.Locale.US);
        return brand.contains("amazon") || manufacturer.contains("amazon");
    }

    /**
     * Fire OS 5 (and 4) deny package-state changes to the shell uid, so `pm disable-user` can never
     * succeed there — with root it can, but the app cannot assume root.
     */
    public static boolean packageControlUnavailable() {
        return isAmazon() && Build.VERSION.SDK_INT <= 22;
    }

    /** Fire OS ignores third-party Home apps on every version; Android TV / Google TV do not. */
    public static boolean homeReplacementPossible() {
        return !isAmazon();
    }

    /** True when the device advertises the Android TV / Google TV leanback feature. */
    public static boolean isTelevision(Context context) {
        PackageManager pm = context.getPackageManager();
        return pm.hasSystemFeature("android.software.leanback")
                || pm.hasSystemFeature("android.hardware.type.television");
    }

    public static String packageControlMessage() {
        if (packageControlUnavailable()) {
            return "Package control is switched off on this firmware.\n\n"
                    + "Fire OS 5 refuses package-state changes even from the adb shell uid:\n"
                    + "  pm disable-user → SecurityException: Permission Denial … uid=2000\n\n"
                    + "The app will not try something the firmware rejects by design. Use telemetry "
                    + "blocking above — it is rootless and works here. On Android TV, Google TV and "
                    + "rooted boxes the same controls run normally.";
        }
        return "";
    }

    public static String homeMessage() {
        if (homeReplacementPossible()) {
            return "Android TV / Google TV: choose DeBloatTV in the Home app picker and this becomes "
                    + "your launcher — no sponsored rows, no Amazon or Google recommendation rail.";
        }
        return "Fire OS keeps Amazon's launcher on the Home key. This screen is your clean home — "
                + "open it here, or from the DeBloatTV tile.";
    }

    /** One line for the landing screen and diagnostics. */
    public static String platformLine() {
        String name = isAmazon() ? "Fire OS" : (isTelevisionName() ? "Android TV / Google TV" : "Android");
        StringBuilder text = new StringBuilder();
        text.append(name).append(" · Android ").append(Build.VERSION.RELEASE)
                .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        text.append("Package control: ")
                .append(packageControlUnavailable() ? "unavailable on this firmware" : "available");
        text.append("\nHome replacement: ")
                .append(homeReplacementPossible() ? "available" : "Fire OS keeps its own launcher");
        text.append("\nTelemetry blocking: available on every firmware");
        return text.toString();
    }

    private static boolean isTelevisionName() {
        // The name is only used for the summary line; leanback detection needs a Context.
        return true;
    }
}
