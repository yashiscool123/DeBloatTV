package com.debloattv.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The firmware's own settings screens, listed from the clean home.
 *
 * <p>The stock launcher's settings gear leads to the same {@link Settings} activities; this class
 * asks the package manager which of them this particular firmware actually has, so the launcher
 * shows a tile only for a screen that will open. Nothing is guessed from the Android version: a
 * Fire OS build without a Bluetooth page simply does not get a Bluetooth tile.</p>
 */
public final class OsSettings {

    /** One settings screen the firmware answered for. */
    public static final class Entry {
        public final String label;
        public final String action;

        Entry(String label, String action) {
            this.label = label;
            this.action = action;
        }
    }

    private OsSettings() {
    }

    /** Every settings screen this app knows how to open, in the order a TV launcher shows them. */
    private static List<Entry> candidates() {
        List<Entry> all = new ArrayList<Entry>();
        all.add(new Entry("Settings", Settings.ACTION_SETTINGS));
        all.add(new Entry("Wi-Fi", Settings.ACTION_WIFI_SETTINGS));
        all.add(new Entry("Network", Settings.ACTION_WIRELESS_SETTINGS));
        all.add(new Entry("Display", Settings.ACTION_DISPLAY_SETTINGS));
        all.add(new Entry("Sound", Settings.ACTION_SOUND_SETTINGS));
        all.add(new Entry("Apps", Settings.ACTION_APPLICATION_SETTINGS));
        all.add(new Entry("Storage", Settings.ACTION_INTERNAL_STORAGE_SETTINGS));
        all.add(new Entry("Accounts", Settings.ACTION_SYNC_SETTINGS));
        all.add(new Entry("Date & time", Settings.ACTION_DATE_SETTINGS));
        all.add(new Entry("Language", Settings.ACTION_LOCALE_SETTINGS));
        all.add(new Entry("Accessibility", Settings.ACTION_ACCESSIBILITY_SETTINGS));
        all.add(new Entry("Bluetooth", Settings.ACTION_BLUETOOTH_SETTINGS));
        all.add(new Entry("Location", Settings.ACTION_LOCATION_SOURCE_SETTINGS));
        all.add(new Entry("Device info", Settings.ACTION_DEVICE_INFO_SETTINGS));
        all.add(new Entry("Home app", Settings.ACTION_HOME_SETTINGS));
        return all;
    }

    /**
     * The candidates this firmware can actually open, one per action.
     *
     * <p>An activity that exists but is disabled is dropped too: a tile that opens nothing is worse
     * than a missing tile on a remote-only screen.</p>
     */
    public static List<Entry> available(Context context) {
        PackageManager pm = context.getPackageManager();
        Map<String, Entry> found = new LinkedHashMap<String, Entry>();
        for (Entry entry : candidates()) {
            if (found.containsKey(entry.action)) {
                continue;
            }
            Intent intent = new Intent(entry.action);
            List<ResolveInfo> matches = pm.queryIntentActivities(intent, 0);
            if (matches != null && !matches.isEmpty()) {
                found.put(entry.action, entry);
            }
        }
        return new ArrayList<Entry>(found.values());
    }

    /** Opens the screen; false when the firmware refuses, so the caller can say so. */
    public static boolean open(Context context, Entry entry) {
        try {
            Intent intent = new Intent(entry.action);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return true;
        } catch (Throwable problem) {
            android.util.Log.i("DebloatTV", "settings: " + entry.action + " refused: " + problem);
            return false;
        }
    }
}
