package com.debloattv.app;

import java.io.File;
import java.lang.reflect.Method;

/**
 * Reads the boot and root properties from the app's own process, so the readout still works on a
 * stick where the app has neither root nor a usable adb shell (the AFTT is exactly that device).
 *
 * <p>{@code android.os.SystemProperties} is a hidden but greylisted API; reflection is wrapped in a
 * {@code Throwable} catch because a vendor build is free to refuse it. Nothing here writes.
 */
public final class BootFacts {

    private static final String[] KEYS = {
            "ro.boot.verifiedbootstate",
            "ro.boot.flash.locked",
            "ro.boot.vbmeta.device_state",
            "ro.oem_unlock_supported",
            "sys.oem_unlock_allowed",
            "ro.boot.veritymode",
            "ro.secure",
            "ro.debuggable",
            "ro.product.device",
            "ro.product.model"
    };

    private BootFacts() {
    }

    /** A getprop-shaped dump from SystemProperties, or null when reflection is refused. */
    public static String propDump() {
        try {
            Class<?> systemProperties = Class.forName("android.os.SystemProperties");
            Method get = systemProperties.getMethod("get", String.class);
            StringBuilder dump = new StringBuilder();
            for (String key : KEYS) {
                Object value = get.invoke(null, key);
                dump.append('[').append(key).append("]: [")
                        .append(value == null ? "" : value).append("]\n");
            }
            return dump.toString();
        } catch (Throwable problem) {
            return null;
        }
    }

    /** The first su binary that exists on this device, or null. */
    public static String suPath() {
        for (String path : Unlock.SU_PATHS) {
            try {
                if (new File(path).exists()) return path;
            } catch (Throwable ignored) {
                // A refused stat is the same answer as a missing file for this readout.
            }
        }
        return null;
    }
}
