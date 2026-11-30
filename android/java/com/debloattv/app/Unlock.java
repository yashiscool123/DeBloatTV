package com.debloattv.app;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Read-only bootloader and root facts, parsed from a {@code getprop} dump.
 *
 * <p>No Android imports: the same class runs on a desktop JVM with
 * {@code javac -d out Unlock.java Check.java}. It never writes a property, never runs
 * {@code fastboot} and never reboots the device — it only reports what the firmware already says,
 * so the app can tell whether a box is a candidate for unlocking instead of claiming it can unlock
 * one.
 */
public final class Unlock {

    /** Where {@code su} lives on the firmwares this app meets, in the usual order. */
    public static final String[] SU_PATHS = {
            "/system/xbin/su",
            "/system/bin/su",
            "/sbin/su",
            "/su/bin/su",
            "/system/sbin/su",
            "/vendor/bin/su"
    };

    public final String verifiedBoot;
    public final String flashLocked;
    public final String deviceState;
    public final String oemSupported;
    public final String oemAllowed;
    public final String verityMode;
    public final String suPath;
    public final boolean suWorks;
    public final Map<String, String> props;

    private Unlock(String verifiedBoot, String flashLocked, String deviceState,
                   String oemSupported, String oemAllowed, String verityMode,
                   String suPath, boolean suWorks, Map<String, String> props) {
        this.verifiedBoot = verifiedBoot;
        this.flashLocked = flashLocked;
        this.deviceState = deviceState;
        this.oemSupported = oemSupported;
        this.oemAllowed = oemAllowed;
        this.verityMode = verityMode;
        this.suPath = suPath;
        this.suWorks = suWorks;
        this.props = props;
    }

    /**
     * @param propDump the output of {@code getprop}, or null when the caller has none
     * @param suPath   an existing su binary the caller found, or null
     * @param suWorks  true when a root shell already answered with uid=0
     */
    public static Unlock read(String propDump, String suPath, boolean suWorks) {
        Map<String, String> props = parse(propDump);
        return new Unlock(
                value(props, "ro.boot.verifiedbootstate"),
                value(props, "ro.boot.flash.locked"),
                value(props, "ro.boot.vbmeta.device_state"),
                value(props, "ro.oem_unlock_supported"),
                value(props, "sys.oem_unlock_allowed"),
                value(props, "ro.boot.veritymode"),
                suPath,
                suWorks,
                props);
    }

    /** Parses {@code [key]: [value]} lines; anything else is ignored. */
    public static Map<String, String> parse(String propDump) {
        Map<String, String> props = new LinkedHashMap<String, String>();
        if (propDump == null) return props;
        for (String raw : propDump.split("\n")) {
            String line = raw.trim();
            int close = line.indexOf("]: [");
            if (!line.startsWith("[") || close < 0) continue;
            int end = line.lastIndexOf(']');
            if (end <= close) continue;
            props.put(line.substring(1, close), line.substring(close + 4, end).trim());
        }
        return props;
    }

    private static String value(Map<String, String> props, String key) {
        String value = props.get(key);
        return value == null ? "" : value.trim();
    }

    /** True when the firmware reports an unlocked bootloader in any of the usual properties. */
    public boolean unlocked() {
        return "orange".equals(verifiedBoot)
                || "0".equals(flashLocked)
                || "unlocked".equals(deviceState);
    }

    /** The one-line answer, with no claim the firmware does not support. */
    public String verdict() {
        if (unlocked()) {
            return "Bootloader reports unlocked: fastboot flashing and root-only tools are possible.";
        }
        if ("1".equals(oemSupported)) {
            return "OEM unlocking is advertised. Turn it on in Developer options, then unlock from a "
                    + "PC with fastboot.";
        }
        if (suWorks) {
            return "A root shell is working, so package and launcher changes can run without "
                    + "unlocking the bootloader.";
        }
        if (suPath != null) {
            return "An su binary exists but refused a root shell, so root is not usable here.";
        }
        return "Locked bootloader and no su. Unlocking needs a device-specific exploit from a PC; "
                + "this screen only reports, it never unlocks or flashes.";
    }

    /** Human-readable lines for the landing screen. */
    public List<String> lines() {
        List<String> out = new ArrayList<String>();
        out.add("Verified boot: " + describeBoot());
        out.add("Boot flash lock: " + describeLock());
        out.add("OEM unlock support: " + describeFlag(oemSupported, "not reported by this firmware"));
        out.add("OEM unlock allowed: " + describeFlag(oemAllowed, "not reported (Developer options)"));
        if (!verityMode.isEmpty()) out.add("dm-verity: " + verityMode);
        out.add("su binary: " + (suPath == null ? "none found" : suPath));
        out.add("Root shell: " + (suWorks ? "working (uid=0)" : "not available"));
        out.add("Verdict: " + verdict());
        return out;
    }

    private String describeBoot() {
        if (verifiedBoot.isEmpty()) return "not reported";
        if ("green".equals(verifiedBoot)) return "green (verified, dm-verity on)";
        if ("orange".equals(verifiedBoot)) return "orange (unlocked, verification off)";
        if ("yellow".equals(verifiedBoot)) return "yellow (signed with a custom key)";
        if ("red".equals(verifiedBoot)) return "red (verification failed)";
        return verifiedBoot;
    }

    private String describeLock() {
        if ("1".equals(flashLocked)) return "locked (1)";
        if ("0".equals(flashLocked)) return "unlocked (0)";
        return flashLocked.isEmpty() ? "not reported" : flashLocked;
    }

    private static String describeFlag(String value, String missing) {
        if ("1".equals(value)) return "yes (1)";
        if ("0".equals(value)) return "no (0)";
        return value.isEmpty() ? missing : value;
    }
}
