package com.debloattv.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Remembers what was changed, so Debloat is re-runnable and Restore always has a list. */
public final class Store {

    private static final String PREFS = "debloattv";
    private static final String KEY_APPLIED = "applied_packages";
    private static final String KEY_BLOCKING = "blocking_enabled";
    private static final String KEY_PKG_SELECTION = "pkg_selected_";
    private static final String KEY_SPEEDUP_SELECTION = "speedup_selected_";
    private static final String KEY_NAME = "home_name";
    private static final String KEY_WALLPAPER = "home_wallpaper";
    private static final String KEY_WEATHER = "home_weather";
    private static final String KEY_BG = "home_background";
    private static final String KEY_ACCENT = "home_accent";
    private static final String KEY_BOOT_HOME = "boot_home";
    private static final String KEY_BOOT_HOME_DEFAULT = "boot_home_on_by_default";
    private static final String KEY_GLASS_STYLE = "home_glass_style";
    private static final String KEY_PROFILES = "theme_profiles";
    private static final String KEY_BOOT_LOGO_PARTITION = "boot_logo_partition";
    private static final String KEY_WALLPAPER_OPACITY = "wallpaper_opacity";
    private static final String KEY_WALLPAPER_SCRIM = "wallpaper_scrim";
    private static final String KEY_WEATHER_INTERVAL = "weather_interval_minutes";
    private static final String KEY_WALLPAPER_MODE = "wallpaper_mode";
    private static final String KEY_BLOCK_IN_APP_ADS = "block_in_app_ads";
    private static final String KEY_ALLOWED_DOMAINS = "domains_allowed";
    private static final String KEY_GRADIENT_START = "home_gradient_start";
    private static final String KEY_GRADIENT_END = "home_gradient_end";
    private static final String KEY_GRADIENT_STOPS = "home_gradient_stops";
    private static final String KEY_GRADIENT_ANGLE = "home_gradient_angle";
    private static final String KEY_ROTATE_FOLDER = "wallpaper_rotate_folder";
    private static final String KEY_ROTATE_ORDER = "wallpaper_rotate_order";
    private static final String KEY_ROTATE_MINUTES = "wallpaper_rotate_minutes";
    private static final String KEY_ONLINE_CATEGORY = "wallpaper_online_category";
    private static final String KEY_CURRENT_PICTURE = "wallpaper_current_picture";
    private static final String KEY_CURRENT_PICTURE_AT = "wallpaper_current_picture_at";
    private static final String KEY_SHOW_CLOCK = "show_clock";
    private static final String KEY_SHOW_WEATHER = "show_weather";
    private static final String KEY_SHOW_IP = "show_ip";
    private static final String KEY_SHOW_MEMORY = "show_memory";
    private static final String KEY_SHOW_STORAGE = "show_storage";
    private static final String KEY_SHOW_CPU = "show_cpu";
    private static final String KEY_SHOW_NETWORK = "show_network";
    private static final String KEY_SHOW_BANDWIDTH = "show_bandwidth";

    public static final String MODE_COLOUR = "colour";
    public static final String MODE_GRADIENT = "gradient";
    public static final String MODE_PICTURE = "picture";
    public static final String MODE_ROTATE = "rotate";
    public static final String MODE_ONLINE = "online";

    public static final int[] ROTATE_INTERVALS = {1, 5, 15, 30, 60, 180, 360};
    public static final int DEFAULT_ROTATE_MINUTES = 30;

    /** Offered in the theme screen; the stored value is clamped to 1..1440 minutes. */
    public static final int[] WEATHER_INTERVALS = {5, 15, 30, 60, 180};
    public static final int DEFAULT_WEATHER_INTERVAL = 30;

    private final SharedPreferences prefs;
    private final Context context;

    public Store(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public Set<String> applied() {
        return new HashSet<String>(prefs.getStringSet(KEY_APPLIED, new HashSet<String>()));
    }

    public void markApplied(String pkg) {
        Set<String> set = applied();
        set.add(pkg);
        prefs.edit().putStringSet(KEY_APPLIED, set).apply();
    }

    public void markRestored(String pkg) {
        Set<String> set = applied();
        set.remove(pkg);
        prefs.edit().putStringSet(KEY_APPLIED, set).apply();
    }

    public void clearApplied() {
        prefs.edit().remove(KEY_APPLIED).apply();
    }

    public String name() {
        return prefs.getString(KEY_NAME, "");
    }

    public void setName(String name) {
        prefs.edit().putString(KEY_NAME, name == null ? "" : name).apply();
    }

    /** Absolute path of the copied wallpaper, or "" for the default background. */
    public String wallpaperPath() {
        return prefs.getString(KEY_WALLPAPER, "");
    }

    public void setWallpaperPath(String path) {
        prefs.edit().putString(KEY_WALLPAPER, path == null ? "" : path).apply();
    }

    /**
     * On by default since 1.9.1: the clean home is the app's own launcher, so a restart lands on it.
     *
     * <p>Installs that predate the change have no {@code boot_home_on_by_default} marker, and their
     * stored {@code false} was the old default rather than a choice, so it is flipped once. After
     * that the marker exists and the checkbox in the app menu is the only thing that decides.</p>
     */
    public boolean startHomeOnBoot() {
        if (!prefs.getBoolean(KEY_BOOT_HOME_DEFAULT, false)) {
            prefs.edit()
                    .putBoolean(KEY_BOOT_HOME, true)
                    .putBoolean(KEY_BOOT_HOME_DEFAULT, true)
                    .apply();
            return true;
        }
        return prefs.getBoolean(KEY_BOOT_HOME, true);
    }

    public void setStartHomeOnBoot(boolean enabled) {
        prefs.edit().putBoolean(KEY_BOOT_HOME, enabled).apply();
    }

    public int bgColor() {
        return prefs.getInt(KEY_BG, Theme.DEFAULT_BACKGROUND);
    }

    public void setBgColor(int color) {
        prefs.edit().putInt(KEY_BG, color).apply();
    }

    public int accentColor() {
        return prefs.getInt(KEY_ACCENT, Theme.DEFAULT_ACCENT);
    }

    public void setAccentColor(int color) {
        prefs.edit().putInt(KEY_ACCENT, color).apply();
    }

    /** Panel finish: auto (frosted smoke on light pages, smoked glass on dark), smoke or milk. */
    public String glassStyle() {
        String stored = prefs.getString(KEY_GLASS_STYLE, ThemeProfile.GLASS_AUTO);
        if (ThemeProfile.GLASS_SMOKE.equals(stored) || ThemeProfile.GLASS_MILK.equals(stored)) {
            return stored;
        }
        return ThemeProfile.GLASS_AUTO;
    }

    public void setGlassStyle(String style) {
        prefs.edit().putString(KEY_GLASS_STYLE, style == null
                ? ThemeProfile.GLASS_AUTO : style).apply();
    }

    // ------------------------------------------------------------ theme profiles
    /** Every saved profile as its text form; written by {@link Profiles}. */
    public Set<String> profileTexts() {
        return new HashSet<String>(prefs.getStringSet(KEY_PROFILES, new HashSet<String>()));
    }

    public void setProfileTexts(Set<String> texts) {
        prefs.edit().putStringSet(KEY_PROFILES,
                texts == null ? new HashSet<String>() : new HashSet<String>(texts)).apply();
    }

    /** The logo partition the user last backed up or wrote, so the screen can preselect it. */
    public String bootLogoPartition() {
        return prefs.getString(KEY_BOOT_LOGO_PARTITION, "");
    }

    public void setBootLogoPartition(String path) {
        prefs.edit().putString(KEY_BOOT_LOGO_PARTITION, path == null ? "" : path).apply();
    }

    /** One saved profile by name, or null. */
    public ThemeProfile profile(String name) {
        for (String text : profileTexts()) {
            ThemeProfile profile = ThemeProfile.fromText(text, "");
            if (profile.name.equalsIgnoreCase(name)) {
                return profile;
            }
        }
        return null;
    }

    /** Cached weather: city, temperature, condition and timestamp, tab separated. */
    public String weatherText() {
        return prefs.getString(KEY_WEATHER, "");
    }

    public void setWeatherText(String value) {
        prefs.edit().putString(KEY_WEATHER, value == null ? "" : value).apply();
    }

    // ------------------------------------------------------------ wallpaper

    /** One of {@link #MODE_COLOUR}, {@link #MODE_GRADIENT}, {@link #MODE_PICTURE}, etc. */
    public String wallpaperMode() {
        String stored = prefs.getString(KEY_WALLPAPER_MODE, null);
        if (stored != null) {
            return stored;
        }
        // Installs from before modes existed had a still picture if a path was chosen.
        return wallpaperPath().length() > 0 ? MODE_PICTURE : MODE_COLOUR;
    }

    /** Wallpaper transparency in percent. 100 is a fully opaque picture; 100 is the default. */
    public int wallpaperOpacity() {
        int value = prefs.getInt(KEY_WALLPAPER_OPACITY, 100);
        return value < 10 ? 10 : (value > 100 ? 100 : value);
    }

    public void setWallpaperOpacity(int percent) {
        int clamped = percent < 10 ? 10 : (percent > 100 ? 100 : percent);
        prefs.edit().putInt(KEY_WALLPAPER_OPACITY, clamped).apply();
    }

    /**
     * The colour layer drawn over a wallpaper. On by default: it is what keeps a bright photo
     * readable. Off means the picture is shown untouched and the panels fall back to glass.
     */
    public boolean wallpaperScrim() {
        return prefs.getBoolean(KEY_WALLPAPER_SCRIM, true);
    }

    public void setWallpaperScrim(boolean enabled) {
        prefs.edit().putBoolean(KEY_WALLPAPER_SCRIM, enabled).apply();
    }

    public void setWallpaperMode(String mode) {
        prefs.edit().putString(KEY_WALLPAPER_MODE, mode).apply();
    }

    public int gradientStart() {
        return prefs.getInt(KEY_GRADIENT_START, Theme.DEFAULT_BACKGROUND);
    }

    public void setGradientStart(int color) {
        prefs.edit().putInt(KEY_GRADIENT_START, color).apply();
    }

    public int gradientEnd() {
        return prefs.getInt(KEY_GRADIENT_END, 0xFF1B2130);
    }

    public void setGradientEnd(int color) {
        prefs.edit().putInt(KEY_GRADIENT_END, color).apply();
    }

    /**
     * The full stop list as {@code #RRGGBB@40|#RRGGBB@100}. Installs from before 1.9.0 have only the
     * two legacy colours, so those are turned into a two-stop list on read.
     */
    public String gradientStopsRaw() {
        String stored = prefs.getString(KEY_GRADIENT_STOPS, "");
        if (stored != null && stored.trim().length() > 0) {
            return stored;
        }
        return Gradient.format(Gradient.defaults(gradientStart(), gradientEnd()));
    }

    public void setGradientStopsRaw(String raw) {
        List<Gradient.Stop> stops = Gradient.parse(raw, gradientStart(), gradientEnd());
        prefs.edit()
                .putString(KEY_GRADIENT_STOPS, Gradient.format(stops))
                .putInt(KEY_GRADIENT_START, stops.get(0).color)
                .putInt(KEY_GRADIENT_END, stops.get(stops.size() - 1).color)
                .apply();
    }

    public List<Gradient.Stop> gradientStops() {
        return Gradient.parse(gradientStopsRaw(), gradientStart(), gradientEnd());
    }

    /** Direction of the gradient in degrees: 0 is left to right, 90 top to bottom. */
    public int gradientAngle() {
        int stored = prefs.getInt(KEY_GRADIENT_ANGLE, Gradient.DEFAULT_ANGLE);
        int normal = ((stored % 360) + 360) % 360;
        return normal;
    }

    public void setGradientAngle(int degrees) {
        prefs.edit().putInt(KEY_GRADIENT_ANGLE, ((degrees % 360) + 360) % 360).apply();
    }

    public String rotateFolder() {
        return prefs.getString(KEY_ROTATE_FOLDER, "");
    }

    public void setRotateFolder(String path) {
        prefs.edit().putString(KEY_ROTATE_FOLDER, path == null ? "" : path).apply();
    }

    /** "sequence" or "random". */
    public String rotateOrder() {
        return "random".equals(prefs.getString(KEY_ROTATE_ORDER, "sequence"))
                ? "random" : "sequence";
    }

    public void setRotateOrder(String order) {
        prefs.edit().putString(KEY_ROTATE_ORDER, order).apply();
    }

    public int rotateMinutes() {
        int value = prefs.getInt(KEY_ROTATE_MINUTES, DEFAULT_ROTATE_MINUTES);
        return value < 1 ? 1 : value;
    }

    public void setRotateMinutes(int minutes) {
        prefs.edit().putInt(KEY_ROTATE_MINUTES, minutes < 1 ? 1 : minutes).apply();
    }

    public String onlineCategory() {
        return prefs.getString(KEY_ONLINE_CATEGORY, WallpaperOnline.DEFAULT_CATEGORY);
    }

    public void setOnlineCategory(String category) {
        prefs.edit().putString(KEY_ONLINE_CATEGORY, category == null
                ? WallpaperOnline.DEFAULT_CATEGORY : category).apply();
    }

    /** Absolute path of the picture currently shown by rotate/online modes. */
    public String currentPicture() {
        return prefs.getString(KEY_CURRENT_PICTURE, "");
    }

    public long currentPictureAt() {
        return prefs.getLong(KEY_CURRENT_PICTURE_AT, 0L);
    }

    public void setCurrentPicture(String path, long at) {
        prefs.edit().putString(KEY_CURRENT_PICTURE, path == null ? "" : path)
                .putLong(KEY_CURRENT_PICTURE_AT, at).apply();
    }

    // ------------------------------------------------------------ widgets

    public boolean showClock() {
        return prefs.getBoolean(KEY_SHOW_CLOCK, true);
    }

    public void setShowClock(boolean on) {
        prefs.edit().putBoolean(KEY_SHOW_CLOCK, on).apply();
    }

    public boolean showWeather() {
        return prefs.getBoolean(KEY_SHOW_WEATHER, true);
    }

    public void setShowWeather(boolean on) {
        prefs.edit().putBoolean(KEY_SHOW_WEATHER, on).apply();
    }

    public boolean showIp() {
        return prefs.getBoolean(KEY_SHOW_IP, false);
    }

    public void setShowIp(boolean on) {
        prefs.edit().putBoolean(KEY_SHOW_IP, on).apply();
    }

    public boolean showMemory() {
        return prefs.getBoolean(KEY_SHOW_MEMORY, false);
    }

    public void setShowMemory(boolean on) {
        prefs.edit().putBoolean(KEY_SHOW_MEMORY, on).apply();
    }

    public boolean showStorage() {
        return prefs.getBoolean(KEY_SHOW_STORAGE, false);
    }

    public void setShowStorage(boolean on) {
        prefs.edit().putBoolean(KEY_SHOW_STORAGE, on).apply();
    }

    public boolean showCpu() {
        return prefs.getBoolean(KEY_SHOW_CPU, false);
    }

    public void setShowCpu(boolean on) {
        prefs.edit().putBoolean(KEY_SHOW_CPU, on).apply();
    }

    public boolean showNetwork() {
        return prefs.getBoolean(KEY_SHOW_NETWORK, false);
    }

    public void setShowNetwork(boolean on) {
        prefs.edit().putBoolean(KEY_SHOW_NETWORK, on).apply();
    }

    public boolean showBandwidth() {
        return prefs.getBoolean(KEY_SHOW_BANDWIDTH, false);
    }

    public void setShowBandwidth(boolean on) {
        prefs.edit().putBoolean(KEY_SHOW_BANDWIDTH, on).apply();
    }

    /** Any live system reading that needs the 2 s refresh loop. */
    public boolean liveStatsVisible() {
        return showMemory() || showStorage() || showCpu() || showNetwork() || showBandwidth() || showIp();
    }

    /** Undo only the widget choices (clock, weather, stats). */
    public void resetWidgets() {
        prefs.edit()
                .remove(KEY_SHOW_CLOCK)
                .remove(KEY_SHOW_WEATHER)
                .remove(KEY_SHOW_IP)
                .remove(KEY_SHOW_MEMORY)
                .remove(KEY_SHOW_STORAGE)
                .remove(KEY_SHOW_CPU)
                .remove(KEY_SHOW_NETWORK)
                .remove(KEY_SHOW_BANDWIDTH)
                .apply();
    }

    /** Undo every home-screen customisation in one step. */
    public void resetHome() {
        prefs.edit()
                .remove(KEY_NAME)
                .remove(KEY_WALLPAPER)
                .remove(KEY_WALLPAPER_MODE)
                .remove(KEY_GRADIENT_START)
                .remove(KEY_GRADIENT_END)
                .remove(KEY_GRADIENT_STOPS)
                .remove(KEY_GRADIENT_ANGLE)
                .remove(KEY_ROTATE_FOLDER)
                .remove(KEY_ROTATE_ORDER)
                .remove(KEY_ROTATE_MINUTES)
                .remove(KEY_ONLINE_CATEGORY)
                .remove(KEY_CURRENT_PICTURE)
                .remove(KEY_CURRENT_PICTURE_AT)
                .remove(KEY_BG)
                .remove(KEY_ACCENT)
                .remove(KEY_GLASS_STYLE)
                .remove(KEY_SHOW_CLOCK)
                .remove(KEY_SHOW_WEATHER)
                .remove(KEY_SHOW_IP)
                .remove(KEY_SHOW_MEMORY)
                .remove(KEY_SHOW_STORAGE)
                .remove(KEY_SHOW_CPU)
                .remove(KEY_SHOW_NETWORK)
                .remove(KEY_SHOW_BANDWIDTH)
                .apply();
    }

    /** How often the clean home refreshes its weather reading, in minutes. */
    public int weatherIntervalMinutes() {
        int value = prefs.getInt(KEY_WEATHER_INTERVAL, DEFAULT_WEATHER_INTERVAL);
        if (value < 1) {
            return 1;
        }
        return value > 1440 ? 1440 : value;
    }

    public void setWeatherIntervalMinutes(int minutes) {
        int clamped = minutes < 1 ? 1 : (minutes > 1440 ? 1440 : minutes);
        prefs.edit().putInt(KEY_WEATHER_INTERVAL, clamped).apply();
    }

    /**
     * The user's wish for telemetry blocking, not the service's momentary state. It is what the
     * boot receiver acts on: on means start the sinkhole after a restart, off means leave it off.
     */
    public boolean blockingDesired() {
        return prefs.getBoolean(KEY_BLOCKING, false);
    }

    public void setBlockingDesired(boolean enabled) {
        prefs.edit().putBoolean(KEY_BLOCKING, enabled).apply();
    }

    /** In-app ad networks (AppLovin, Unity, ironSource, ...) are blocked by default. */
    public boolean blockInAppAds() {
        return prefs.getBoolean(KEY_BLOCK_IN_APP_ADS, true);
    }

    public void setBlockInAppAds(boolean enabled) {
        prefs.edit().putBoolean(KEY_BLOCK_IN_APP_ADS, enabled).apply();
    }

    /**
     * Domains the user chose to let through. Ticking a tracker off on the Debloat screen stores it
     * here; everything else in {@link Blocklist} stays blocked. Empty means "block all of them".
     */
    public Set<String> allowedDomains() {
        return new HashSet<String>(prefs.getStringSet(KEY_ALLOWED_DOMAINS, new HashSet<String>()));
    }

    public boolean isDomainAllowed(String domain) {
        return domain != null && prefs.getStringSet(KEY_ALLOWED_DOMAINS, new HashSet<String>())
                .contains(domain);
    }

    public void setDomainAllowed(String domain, boolean allowed) {
        if (domain == null || domain.length() == 0) {
            return;
        }
        Set<String> current = allowedDomains();
        if (allowed) {
            current.add(domain);
        } else {
            current.remove(domain);
        }
        prefs.edit().putStringSet(KEY_ALLOWED_DOMAINS, current).apply();
    }

    /** Puts every tracker back on the blocklist. */
    public void clearAllowedDomains() {
        prefs.edit().remove(KEY_ALLOWED_DOMAINS).apply();
    }

    /** Tick state of a debloat row, so the list looks the same after a restart. */
    public boolean packageSelected(String pkg, boolean fallback) {
        return prefs.getBoolean(KEY_PKG_SELECTION + pkg, fallback);
    }

    public void setPackageSelected(String pkg, boolean selected) {
        prefs.edit().putBoolean(KEY_PKG_SELECTION + pkg, selected).apply();
    }

    /** Tick state of a speedup action. */
    public boolean actionSelected(String key, boolean fallback) {
        return prefs.getBoolean(KEY_SPEEDUP_SELECTION + key, fallback);
    }

    public void setActionSelected(String key, boolean selected) {
        prefs.edit().putBoolean(KEY_SPEEDUP_SELECTION + key, selected).apply();
    }

    public int animationBackup(String key) {
        return prefs.getInt("anim_" + key, -1);
    }

    public void backupAnimation(String key, int value) {
        if (animationBackup(key) < 0) {
            prefs.edit().putInt("anim_" + key, value).apply();
        }
    }

    public void clearAnimationBackup() {
        prefs.edit().remove("anim_window_animation_scale")
                .remove("anim_transition_animation_scale")
                .remove("anim_animator_duration_scale").apply();
    }

    /** Writes a readable report the user can keep, on shared storage when it is writable. */
    public String writeReport(String title, String body) {
        String stamp = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(new Date());
        File dir = new File(Environment.getExternalStorageDirectory(), "DebloatTV");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        File file = new File(dir, title + "-" + stamp + ".txt");
        StringBuilder text = new StringBuilder();
        text.append("DebloatTV ").append(title).append('\n');
        text.append("Device: ").append(android.os.Build.MANUFACTURER).append(' ')
                .append(android.os.Build.MODEL).append('\n');
        text.append("Android ").append(android.os.Build.VERSION.RELEASE)
                .append(" (SDK ").append(android.os.Build.VERSION.SDK_INT).append(")\n");
        text.append("When: ").append(stamp).append("\n\n");
        text.append(body).append('\n');
        try {
            FileWriter writer = new FileWriter(file, false);
            writer.write(text.toString());
            writer.close();
            return file.getAbsolutePath();
        } catch (Exception e) {
            return "could not write report: " + e.getMessage();
        }
    }

    // ------------------------------------------------------------ settings backup

    /**
     * Every stored preference with its type, so a backup can put the app back exactly as it was.
     * Used by {@link Backup} before an action that changes more than the screen the user is on.
     */
    public java.util.Map<String, String> snapshot() {
        java.util.Map<String, String> out = new java.util.TreeMap<String, String>();
        for (java.util.Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            Object value = entry.getValue();
            if (value instanceof String) {
                out.put(entry.getKey(), "S|" + value);
            } else if (value instanceof Integer) {
                out.put(entry.getKey(), "I|" + value);
            } else if (value instanceof Boolean) {
                out.put(entry.getKey(), "B|" + value);
            } else if (value instanceof Long) {
                out.put(entry.getKey(), "L|" + value);
            } else if (value instanceof Float) {
                out.put(entry.getKey(), "F|" + value);
            } else if (value instanceof Set) {
                Set<?> set = (Set<?>) value;
                StringBuilder joined = new StringBuilder();
                for (Object item : set) {
                    if (joined.length() > 0) {
                        joined.append('\u0001');
                    }
                    joined.append(String.valueOf(item));
                }
                out.put(entry.getKey(), "SS|" + joined);
            }
        }
        return out;
    }

    /** Writes a snapshot back, replacing the current preferences in one synchronous commit. */
    public void restore(java.util.Map<String, String> data) {
        if (data == null) {
            return;
        }
        SharedPreferences.Editor editor = prefs.edit().clear();
        for (java.util.Map.Entry<String, String> entry : data.entrySet()) {
            String encoded = entry.getValue();
            int split = encoded.indexOf('|');
            if (split <= 0) {
                continue;
            }
            String type = encoded.substring(0, split);
            String value = encoded.substring(split + 1);
            try {
                if ("S".equals(type)) {
                    editor.putString(entry.getKey(), value);
                } else if ("I".equals(type)) {
                    editor.putInt(entry.getKey(), Integer.parseInt(value));
                } else if ("B".equals(type)) {
                    editor.putBoolean(entry.getKey(), Boolean.parseBoolean(value));
                } else if ("L".equals(type)) {
                    editor.putLong(entry.getKey(), Long.parseLong(value));
                } else if ("F".equals(type)) {
                    editor.putFloat(entry.getKey(), Float.parseFloat(value));
                } else if ("SS".equals(type)) {
                    Set<String> set = new HashSet<String>();
                    for (String item : value.split("\u0001")) {
                        if (item.length() > 0) {
                            set.add(item);
                        }
                    }
                    editor.putStringSet(entry.getKey(), set);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        editor.commit();
    }

    public static List<String> lines(String text) {
        List<String> out = new ArrayList<String>();
        if (text == null) {
            return out;
        }
        for (String line : text.split("\n")) {
            String clean = line.replace("\r", "").trim();
            if (clean.length() > 0) {
                out.add(clean);
            }
        }
        return out;
    }
}
