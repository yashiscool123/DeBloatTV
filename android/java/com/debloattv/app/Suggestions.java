package com.debloattv.app;

import android.content.Context;
import android.content.pm.PackageManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The built-in suggestions: TV bloatware that is commonly installed by manufacturers, and the RAM
 * readers used to point at what is actually occupying memory right now.
 *
 * <p>Every bloat entry is only offered when its package is installed on this device, so an entry
 * that does not match this firmware's naming simply never appears. Nothing here uninstalls anything;
 * the screen disables packages through {@link Shell} where the firmware allows package control and
 * shows the manual {@code adb uninstall} command for the rest.</p>
 */
public final class Suggestions {

    /** Removing it leaves no other feature broken. */
    public static final int SAFE = 0;
    /** Safe only when the user does not use that service. */
    public static final int CAUTION = 1;

    public static final class Bloat {
        public final String pkg;
        public final String name;
        public final String note;
        public final String group;
        public final int risk;

        Bloat(String group, int risk, String pkg, String name, String note) {
            this.group = group;
            this.risk = risk;
            this.pkg = pkg;
            this.name = name;
            this.note = note;
        }
    }

    private static final String FIRE_TV = "Fire TV preloads";
    private static final String GOOGLE_TV = "Android TV / Google TV preloads";
    private static final String STREAMING = "Apps the box came with (safe if you do not use them)";

    private static final List<Bloat> LIST = new ArrayList<Bloat>();

    static {
        // ------------------------------------------------------------ Fire TV
        add(FIRE_TV, SAFE, "com.amazon.ags.app", "Amazon GameCircle",
                "Achievements and leaderboards for games. Removing it does not affect any game's "
                        + "ability to run.");
        add(FIRE_TV, CAUTION, "com.amazon.mp3", "Amazon Music",
                "Music player and store. Remove only if you stream music from somewhere else.");
        add(FIRE_TV, CAUTION, "com.amazon.bueller.photos", "Amazon Photos",
                "Photo backup and the photo slideshow. Safe to remove if you never open it.");
        add(FIRE_TV, CAUTION, "com.amazon.kindle", "Kindle",
                "Book reader. It is barely usable with a TV remote.");
        add(FIRE_TV, CAUTION, "com.amazon.cloud9", "Amazon Silk browser",
                "Amazon's own web browser, preloaded on many Fire TV builds.");
        add(FIRE_TV, SAFE, "com.amazon.sharingservice.android.client.proxy", "Send-to-device proxy",
                "Lets the Amazon phone app push links and photos to this box. Nothing on the TV "
                        + "itself needs it.");
        add(FIRE_TV, SAFE, "com.amazon.tv.zoetrope", "Fire TV home screen animation",
                "Cosmetic animations on Amazon's launcher. Purely visual.");
        add(FIRE_TV, SAFE, "com.amazon.ftv.screensaver", "Fire TV screensaver",
                "The photo screensaver that runs while the TV idles. The clean home replaces it.");

        // ------------------------------------------------------------ Android TV / Google TV
        add(GOOGLE_TV, SAFE, "com.google.android.videos", "Play Movies & TV",
                "Google's film and TV store, folded into YouTube in 2021. The app does nothing useful "
                        + "now.");
        add(GOOGLE_TV, SAFE, "com.google.android.music", "Google Play Music",
                "Discontinued in 2020; the app is dead weight on an old box.");
        add(GOOGLE_TV, SAFE, "com.google.android.apps.magazines", "Google Newsstand",
                "Discontinued magazine store.");
        add(GOOGLE_TV, SAFE, "com.google.android.play.games", "Google Play Games",
                "Achievements and game sign-in. Games still launch without it.");

        // ------------------------------------------------------------ preinstalled streaming apps
        add(STREAMING, CAUTION, "com.netflix.ninja", "Netflix",
                "Streaming app that many boxes preinstall. Remove it only if you do not watch Netflix "
                        + "on this TV.");
        add(STREAMING, CAUTION, "com.google.android.youtube.tv", "YouTube for Android TV",
                "Preinstalled YouTube. Removing it does not block the website.");
        add(STREAMING, CAUTION, "com.amazon.amazonvideo.livingroom", "Prime Video (Android TV)",
                "Amazon's player on Android TV / Google TV boxes.");
        add(STREAMING, CAUTION, "com.disney.disneyplus", "Disney+",
                "Streaming app. Remove only if unused.");
        add(STREAMING, CAUTION, "com.hulu.plus", "Hulu",
                "Streaming app. Remove only if unused.");
        add(STREAMING, CAUTION, "com.spotify.tv.android", "Spotify TV",
                "Music streaming app. Remove only if unused.");
        add(STREAMING, CAUTION, "com.plexapp.android", "Plex",
                "Media server client. Remove only if you do not use Plex.");
        add(STREAMING, CAUTION, "com.crunchyroll.crunchyroid", "Crunchyroll",
                "Anime streaming app. Remove only if unused.");
        add(STREAMING, CAUTION, "com.peacocktv.peacockandroid", "Peacock",
                "Streaming app. Remove only if unused.");
        add(STREAMING, CAUTION, "com.hbo.hbonow", "HBO (legacy Max app)",
                "The older HBO Now / Max package. Remove only if unused.");
        add(STREAMING, CAUTION, "com.sling", "Sling TV",
                "Live TV streaming app. Remove only if unused.");
        add(STREAMING, CAUTION, "com.tubitv", "Tubi",
                "Ad-supported streaming app. Remove only if unused.");
    }

    private Suggestions() {
    }

    private static void add(String group, int risk, String pkg, String name, String note) {
        LIST.add(new Bloat(group, risk, pkg, name, note));
    }

    /** Every prebuilt entry, installed or not. */
    public static List<Bloat> all() {
        return Collections.unmodifiableList(LIST);
    }

    public static boolean isInstalled(Context context, String pkg) {
        try {
            context.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable missing) {
            return false;
        }
    }

    /**
     * The entries whose exact package is installed here, in list order. Anything the app must never
     * touch ({@link Catalog#isProtected}) is dropped even if it somehow matched.
     */
    public static List<Bloat> installed(Context context) {
        List<Bloat> found = new ArrayList<Bloat>();
        for (Bloat bloat : LIST) {
            if (Catalog.isProtected(bloat.pkg)) {
                continue;
            }
            if (isInstalled(context, bloat.pkg)) {
                found.add(bloat);
            }
        }
        return found;
    }

    /** Reads {@link Meminfo} for the screen. */
    public static List<Meminfo.RamUser> topRam(String dumpsys, int limit) {
        return Meminfo.parse(dumpsys, limit);
    }

    /** Real package name behind a process name, or "" when it is not an app process. */
    public static String packageOf(String process) {
        if (process == null || process.length() == 0) {
            return "";
        }
        if (process.startsWith("/")) {
            return "";
        }
        return process.indexOf(':') > 0 ? process.substring(0, process.indexOf(':')) : process;
    }

    /** "com.foo (pid 1)" -> a readable app label, or the package name when it has no label. */
    public static String labelOf(Context context, String process) {
        String pkg = packageOf(process);
        if (pkg.length() == 0) {
            int slash = process.lastIndexOf('/');
            return slash >= 0 ? process.substring(slash + 1) : process;
        }
        PackageManager pm = context.getPackageManager();
        try {
            android.content.pm.ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(info);
            if (label != null && label.length() > 0 && !label.toString().equals(pkg)) {
                return label.toString();
            }
        } catch (Throwable missing) {
        }
        return pkg;
    }

    /** "1.2 GB" style, from a PSS figure in kB. */
    public static String memory(long kb) {
        if (kb < 0) {
            return "—";
        }
        return Ui.bytes(kb * 1024L);
    }
}
