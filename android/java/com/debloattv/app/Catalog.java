package com.debloattv.app;

import java.util.ArrayList;
import java.util.List;

/**
 * Curated debloat lists. Everything goes through {@link #isProtected(String)} first, so a package
 * Android or the TV middleware needs can never be disabled, whatever is ticked.
 */
public final class Catalog {

    public static final class Item {
        public final String pkg;
        public final String label;
        public final String risk;
        public final boolean defaultOn;

        Item(String pkg, String label, String risk, boolean defaultOn) {
            this.pkg = pkg;
            this.label = label;
            this.risk = risk;
            this.defaultOn = defaultOn;
        }
    }

    private Catalog() {
    }

    public static boolean isFireTv() {
        String brand = android.os.Build.BRAND == null ? "" : android.os.Build.BRAND.toLowerCase();
        String manufacturer = android.os.Build.MANUFACTURER == null ? ""
                : android.os.Build.MANUFACTURER.toLowerCase();
        return brand.contains("amazon") || manufacturer.contains("amazon");
    }

    /** Never disable these: Android core, TV middleware, or what makes the set work. */
    public static boolean isProtected(String pkg) {
        if (pkg == null) {
            return true;
        }
        String p = pkg.trim();
        if (p.length() == 0 || p.equals("android")) {
            return true;
        }
        String[] blocked = {
                "android.ext.services", "android.ext.shared",
                "com.android.", "com.google.android.overlay.modules",
                "com.google.android.gms", "com.google.android.gsf",
                "com.google.android.packageinstaller", "com.google.android.permissioncontroller",
                "com.google.android.tv.frameworkpackagestubs", "com.google.android.tv.remote.service",
                "com.cltv.mal", "com.mediatek.tis", "com.mediatek.tv.service", "com.mediatek.tv.agent",
                "com.amazon.tv.launcher", "com.amazon.venezia", "com.amazon.device.software.ota",
                "com.amazon.tv.livetv", "com.amazon.avod",
                "com.cvte.tv.launcher", "com.cvte.middleware"
        };
        for (String b : blocked) {
            if (p.equals(b) || (b.endsWith(".") && p.startsWith(b))) {
                return true;
            }
        }
        return false;
    }

    /** Telemetry and advertising, safe to disable on the platforms where disabling works. */
    public static List<Item> telemetry() {
        List<Item> items = new ArrayList<Item>();
        if (isFireTv()) {
            items.add(new Item("com.amazon.device.metrics", "Fire OS metrics collector", null, true));
            items.add(new Item("com.amazon.metrics.api", "Fire OS metrics API", null, true));
            items.add(new Item("com.amazon.hybridadidservice", "Hybrid advertising ID", null, true));
            items.add(new Item("com.amazon.tv.arc", "Viewing/usage reporting", null, true));
            items.add(new Item("com.amazon.recess", "Usage statistics", null, true));
            items.add(new Item("com.amazon.device.logmanager", "Log uploader", null, true));
            items.add(new Item("com.amazon.bueller.notification", "Amazon notifications", null, true));
            items.add(new Item("com.amazon.device.crashmanager", "Crash reporting uploader", null, true));
        } else {
            items.add(new Item("com.google.android.tvrecommendations", "Recommendation rows / sponsored content", null, true));
            items.add(new Item("com.google.android.apps.tv.dreamx", "Ambient screensaver", null, true));
            items.add(new Item("com.google.android.videos", "Play Movies preload", null, true));
        }
        return items;
    }

    /** Ads and content rows: disabling changes the home screen, so the user chooses. */
    public static List<Item> adsAndRecommendations() {
        List<Item> items = new ArrayList<Item>();
        if (isFireTv()) {
            items.add(new Item("com.amazon.tv.turnstile", "Sponsored/home content service",
                    "May change the Fire TV home rows", false));
        } else {
            items.add(new Item("com.google.android.apps.tv.launcherx", "Google TV launcher",
                    "Only after another launcher is Home", false));
            items.add(new Item("com.google.android.leanbacklauncher", "Android TV launcher",
                    "Only after another launcher is Home", false));
        }
        return items;
    }

    /** Optional extras that people may rely on. Off by default, with a plain warning. */
    public static List<Item> optional() {
        List<Item> items = new ArrayList<Item>();
        if (isFireTv()) {
            items.add(new Item("com.amazon.tv.zoetrope", "Home screen animation",
                    "Cosmetic only", false));
            items.add(new Item("com.amazon.ftv.screensaver", "Amazon screensaver (promoted content)",
                    "The TV falls back to the system screensaver", false));
            items.add(new Item("com.amazon.imdb.tv.android.app", "Freevee / IMDb TV app",
                    "Removes a preloaded streaming app", false));
        } else {
            items.add(new Item("com.google.android.katniss", "Google Assistant",
                    "Voice search stops working", false));
            items.add(new Item("com.google.android.apps.mediashell", "Chromecast receiver",
                    "Casting from phones stops working", false));
            items.add(new Item("com.google.android.tungsten.setupwraith", "Setup wizard",
                    "May take the saved Wi-Fi network with it", false));
        }
        return items;
    }
}
