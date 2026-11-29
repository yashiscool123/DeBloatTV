package com.debloattv.app;

/**
 * Why an installed app cannot run on this firmware.
 *
 * Deliberately free of Android imports: the decision is a pure function of the package's own numbers
 * and the device's, so it can be compiled and run on a desktop JVM like {@code Blocklist} and
 * {@code Meminfo}.
 *
 * The case this exists for: an APK installs fine because its {@code minSdkVersion} is low, but its
 * {@code targetSdkVersion} is high and it calls newer framework methods at runtime. File Manager Plus
 * 3.8.4 (targetSdk 36) dies at process start inside its own ContentProvider with
 * {@code NoSuchMethodError: No virtual method getSystemService(Ljava/lang/Class;)} - an API 23 method
 * on an API 22 firmware. Nothing outside that app can fix it; the only remedies are an older build of
 * the app or a different app.
 *
 * The second case is native code: an APK that only carries {@code lib/x86} on an ARM stick cannot load
 * its libraries either ({@code UnsatisfiedLinkError: couldn't find "libm7.so"}).
 */
public final class AppCompat {

    private AppCompat() {
    }

    /**
     * @param targetSdk  the package's {@code targetSdkVersion}
     * @param deviceSdk  {@code Build.VERSION.SDK_INT}
     * @param apkAbis    ABIs the APK carries native libraries for, or null when it carries none
     * @param deviceAbis the device's supported ABIs
     * @return a plain-language reason the app cannot work here, or null when nothing is known to be wrong
     */
    public static String reason(int targetSdk, int deviceSdk, String[] apkAbis, String[] deviceAbis) {
        if (targetSdk > deviceSdk) {
            return "built for Android " + releaseName(targetSdk) + " (API " + targetSdk
                    + "); this firmware is Android " + releaseName(deviceSdk) + " (API " + deviceSdk
                    + ") — it can crash where APIs newer than " + deviceSdk + " are called";
        }
        if (apkAbis != null && apkAbis.length > 0 && deviceAbis != null && deviceAbis.length > 0) {
            for (String device : deviceAbis) {
                for (String packaged : apkAbis) {
                    if (device != null && device.equals(packaged)) {
                        return null;
                    }
                }
            }
            return "carries " + join(apkAbis) + " native code only; this device is " + join(deviceAbis);
        }
        return null;
    }

    /**
     * ABI folders (arm64-v8a, armeabi-v7a, x86…) an APK actually carries native code for, or null
     * when it carries none. Reads the APK's own entry names, so the answer is the file's, not a guess
     * from the package flags. Android-free and public so it can be checked on a desktop JVM against
     * real APKs.
     */
    public static String[] apkAbis(String apkPath) {
        if (apkPath == null) {
            return null;
        }
        java.util.zip.ZipFile zip = null;
        try {
            zip = new java.util.zip.ZipFile(apkPath);
            java.util.List<String> abis = new java.util.ArrayList<String>();
            java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                java.util.zip.ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.startsWith("lib/")) {
                    continue;
                }
                int slash = name.indexOf('/', 4);
                if (slash <= 4) {
                    continue;
                }
                String abi = name.substring(4, slash);
                if (!abis.contains(abi)) {
                    abis.add(abi);
                }
            }
            if (abis.isEmpty()) {
                return null;
            }
            java.util.Collections.sort(abis);
            return abis.toArray(new String[abis.size()]);
        } catch (Throwable unreadable) {
            return null;
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Marketing name for an API level, so the message reads as Android 6.0 rather than "API 23". */
    public static String releaseName(int api) {
        switch (api) {
            case 21: return "5.0";
            case 22: return "5.1";
            case 23: return "6.0";
            case 24: return "7.0";
            case 25: return "7.1";
            case 26: return "8.0";
            case 27: return "8.1";
            case 28: return "9";
            case 29: return "10";
            case 30: return "11";
            case 31: return "12";
            case 32: return "12L";
            case 33: return "13";
            case 34: return "14";
            case 35: return "15";
            case 36: return "16";
            default: return "API " + api;
        }
    }

    private static String join(String[] values) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                text.append("/");
            }
            text.append(values[i]);
        }
        return text.toString();
    }
}
