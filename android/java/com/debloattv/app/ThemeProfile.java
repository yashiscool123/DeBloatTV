package com.debloattv.app;

/**
 * One exportable home look: colours, background mode, gradient, glass style, wallpaper and the
 * widget choices, as a small text record.
 *
 * <p>The text form is the profile file inside an exported package ({@code profile.txt}), so a profile
 * stays readable and can be edited by hand. Android-free on purpose: the parsing is testable on a
 * desktop JVM, and only {@link Profiles} touches files and bitmaps.</p>
 */
public final class ThemeProfile {

    public static final String CURRENT_NAME = "Current theme";
    public static final String MILKY_NAME = "Milky Glass";
    public static final String GLASS_AUTO = "auto";
    public static final String GLASS_SMOKE = "smoke";
    public static final String GLASS_MILK = "milk";

    public String name = CURRENT_NAME;
    public int background = Theme.DEFAULT_BACKGROUND;
    public int accent = Theme.DEFAULT_ACCENT;
    public String mode = Store.MODE_COLOUR;
    public String gradient = "";
    public int angle = Gradient.DEFAULT_ANGLE;
    public String glass = GLASS_AUTO;
    /** Wallpaper transparency in percent; 100 is fully opaque. */
    public int opacity = 100;
    /** Whether the theme colour layer is drawn over the wallpaper. */
    public boolean scrim = true;
    public boolean clock = true;
    public boolean weather = true;
    public boolean ip;
    public boolean memory;
    public boolean storage;
    public boolean cpu;
    public boolean network;
    public boolean bandwidth;

    /** A flat colour wallpaper that is generated on import (used by Milky Glass). 0 means none. */
    public int solidWallpaper;
    /** The wallpaper picture inside the package, or null when the profile has none. */
    public byte[] wallpaper;
    /** Built-ins always appear in the list and cannot be deleted. */
    public boolean builtIn;

    public static ThemeProfile capture(Store store, String name) {
        ThemeProfile profile = new ThemeProfile();
        profile.name = name;
        profile.background = store.bgColor();
        profile.accent = store.accentColor();
        profile.mode = store.wallpaperMode();
        profile.gradient = store.gradientStopsRaw();
        profile.angle = store.gradientAngle();
        profile.glass = store.glassStyle();
        profile.opacity = store.wallpaperOpacity();
        profile.scrim = store.wallpaperScrim();
        profile.clock = store.showClock();
        profile.weather = store.showWeather();
        profile.ip = store.showIp();
        profile.memory = store.showMemory();
        profile.storage = store.showStorage();
        profile.cpu = store.showCpu();
        profile.network = store.showNetwork();
        profile.bandwidth = store.showBandwidth();
        return profile;
    }

    /** Writes the look into the store. The wallpaper file itself is handled by {@link Profiles}. */
    public void applyTo(Store store) {
        store.setBgColor(background);
        store.setAccentColor(accent);
        store.setGradientStopsRaw(gradient == null || gradient.length() == 0
                ? Gradient.format(Gradient.defaults(background, Theme.shade(background, 1.4f)))
                : gradient);
        store.setGradientAngle(angle);
        store.setGlassStyle(glass);
        store.setWallpaperOpacity(opacity);
        store.setWallpaperScrim(scrim);
        store.setWallpaperMode(mode);
        store.setShowClock(clock);
        store.setShowWeather(weather);
        store.setShowIp(ip);
        store.setShowMemory(memory);
        store.setShowStorage(storage);
        store.setShowCpu(cpu);
        store.setShowNetwork(network);
        store.setShowBandwidth(bandwidth);
    }

    public String toText() {
        StringBuilder text = new StringBuilder();
        text.append("version=1\n");
        text.append("name=").append(name).append('\n');
        text.append("background=").append(Theme.hex(background)).append('\n');
        text.append("accent=").append(Theme.hex(accent)).append('\n');
        text.append("mode=").append(mode).append('\n');
        text.append("gradient=").append(gradient).append('\n');
        text.append("angle=").append(angle).append('\n');
        text.append("glass=").append(glass).append('\n');
        text.append("opacity=").append(opacity).append('\n');
        text.append("scrim=").append(scrim).append('\n');
        text.append("solid_wallpaper=").append(solidWallpaper == 0 ? "" : Theme.hex(solidWallpaper))
                .append('\n');
        text.append("clock=").append(clock).append('\n');
        text.append("weather=").append(weather).append('\n');
        text.append("ip=").append(ip).append('\n');
        text.append("memory=").append(memory).append('\n');
        text.append("storage=").append(storage).append('\n');
        text.append("cpu=").append(cpu).append('\n');
        text.append("network=").append(network).append('\n');
        text.append("bandwidth=").append(bandwidth).append('\n');
        return text.toString();
    }

    public static ThemeProfile fromText(String text, String fallbackName) {
        ThemeProfile profile = new ThemeProfile();
        profile.name = fallbackName;
        if (text == null) {
            return profile;
        }
        for (String line : text.split("\n")) {
            int split = line.indexOf('=');
            if (split <= 0) {
                continue;
            }
            String key = line.substring(0, split).trim();
            String value = line.substring(split + 1).trim();
            if ("name".equals(key) && value.length() > 0) {
                profile.name = value;
            } else if ("background".equals(key)) {
                profile.background = Theme.parse(value, profile.background);
            } else if ("accent".equals(key)) {
                profile.accent = Theme.parse(value, profile.accent);
            } else if ("mode".equals(key)) {
                profile.mode = value.length() == 0 ? Store.MODE_COLOUR : value;
            } else if ("gradient".equals(key)) {
                profile.gradient = value;
            } else if ("angle".equals(key)) {
                try {
                    profile.angle = Integer.parseInt(value);
                } catch (NumberFormatException ignored) {
                }
            } else if ("glass".equals(key)) {
                profile.glass = value.length() == 0 ? GLASS_AUTO : value;
            } else if ("opacity".equals(key)) {
                try {
                    profile.opacity = Integer.parseInt(value);
                } catch (NumberFormatException ignored) {
                }
            } else if ("scrim".equals(key)) {
                profile.scrim = "true".equals(value);
            } else if ("solid_wallpaper".equals(key) && value.length() > 0) {
                profile.solidWallpaper = Theme.parse(value, 0);
            } else if ("clock".equals(key)) {
                profile.clock = "true".equals(value);
            } else if ("weather".equals(key)) {
                profile.weather = "true".equals(value);
            } else if ("ip".equals(key)) {
                profile.ip = "true".equals(value);
            } else if ("memory".equals(key)) {
                profile.memory = "true".equals(value);
            } else if ("storage".equals(key)) {
                profile.storage = "true".equals(value);
            } else if ("cpu".equals(key)) {
                profile.cpu = "true".equals(value);
            } else if ("network".equals(key)) {
                profile.network = "true".equals(value);
            } else if ("bandwidth".equals(key)) {
                profile.bandwidth = "true".equals(value);
            }
        }
        return profile;
    }

    /** A short, filesystem-safe version of the name for the exported package. */
    public String slug() {
        String clean = name.toLowerCase(java.util.Locale.US).replaceAll("[^a-z0-9._-]+", "-");
        clean = clean.replaceAll("^-+|-+$", "");
        return clean.length() == 0 ? "profile" : clean;
    }

    @Override
    public String toString() {
        return name;
    }
}
