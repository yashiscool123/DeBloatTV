package com.debloattv.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;

/**
 * Brings the DNS sinkhole back after a reboot, and — opt-in — opens the clean home screen after a
 * boot.
 *
 * <p>Fire OS sends {@code BOOT_COMPLETED} as an ordered broadcast and keeps it queued behind a long
 * list of Amazon boot broadcasts, so on this firmware it can arrive minutes late or not at all.
 * The screen-on and user-present broadcasts do arrive early, so those are the triggers that make
 * the clean home appear at boot; they only act inside the first few minutes of uptime, so later
 * wake-ups are untouched. A short alarm retries the launch after the launcher has drawn.</p>
 */
public class BootReceiver extends BroadcastReceiver {

    public static final String ACTION_BOOT_HOME = "com.debloattv.app.BOOT_HOME";
    public static final String ACTION_BOOT_VPN = "com.debloattv.app.BOOT_VPN";
    private static final String TAG = "DebloatTV";
    /** Retries after the boot broadcasts: Amazon's launcher can draw over us once more before idle. */
    private static final long[] HOME_RETRY_DELAYS_MS = {8000L, 40000L};
    /** Only act while the TV is still booting: 4 minutes of uptime. */
    private static final long BOOT_WINDOW_MS = 4 * 60 * 1000L;

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        Log.i(TAG, "boot: receive " + action + " (uptime " + SystemClock.elapsedRealtime() + " ms)");

        if (ACTION_BOOT_HOME.equals(action)) {
            maybeOpenHome(context, "retry");
            return;
        }
        if (ACTION_BOOT_VPN.equals(action)) {
            resumeBlocking(context);
            return;
        }

        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action);
        boolean arrival = Intent.ACTION_SCREEN_ON.equals(action)
                || Intent.ACTION_USER_PRESENT.equals(action);
        if (!boot && !arrival) {
            return;
        }

        Store store = new Store(context);
        if (boot) {
            try {
                if (store.blockingDesired()) {
                    TelemetryVpn.start(context);
                    Log.i(TAG, "boot: telemetry blocking restarted");
                    // The tunnel is often refused before the network is ready on this firmware.
                    scheduleVpnRetry(context, 20000L, 2);
                    scheduleVpnRetry(context, 60000L, 3);
                } else {
                    Log.i(TAG, "boot: telemetry blocking is off by choice, not starting");
                }
            } catch (Throwable problem) {
                Log.i(TAG, "boot: blocking did not restart: " + problem);
            }
        }

        if (store.startHomeOnBoot()) {
            maybeOpenHome(context, action);
            scheduleRetry(context);
        }
    }

    private void maybeOpenHome(Context context, String reason) {
        if (SystemClock.elapsedRealtime() > BOOT_WINDOW_MS) {
            return;
        }
        openHome(context, reason);
    }

    /** Starts the clean home in its own task, so it works from a receiver or a service. */
    public static void openHome(Context context, String reason) {
        Intent home = new Intent(context, HomeActivity.class);
        home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            context.startActivity(home);
            Log.i(TAG, "home: opened (" + reason + ")");
        } catch (Throwable problem) {
            Log.i(TAG, "home: refused (" + reason + "): " + problem);
        }
    }

    /** Asks for a fresh VPN attempt later; used when the firmware detaches a boot-time tunnel. */
    public static void retryBlocking(Context context, long delayMs) {
        if (!new Store(context).blockingDesired()) {
            return;
        }
        scheduleVpnRetry(context, delayMs, (int) (SystemClock.elapsedRealtime() % 1000) + 10);
        Log.i(TAG, "vpn: retry scheduled in " + delayMs + " ms");
    }

    private static void resumeBlocking(Context context) {
        if (new Store(context).blockingDesired() && !TelemetryVpn.isActive(context)) {
            TelemetryVpn.start(context);
            Log.i(TAG, "vpn: asking the sinkhole to start again");
        }
    }

    private static void scheduleVpnRetry(Context context, long delayMs, int requestCode) {
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) {
            return;
        }
        Intent retry = new Intent(context, BootReceiver.class).setAction(ACTION_BOOT_VPN);
        PendingIntent pending = PendingIntent.getBroadcast(context, requestCode, retry,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        alarms.set(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + delayMs, pending);
    }

    private void scheduleRetry(Context context) {
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) {
            return;
        }
        for (int i = 0; i < HOME_RETRY_DELAYS_MS.length; i++) {
            Intent retry = new Intent(context, BootReceiver.class).setAction(ACTION_BOOT_HOME);
            PendingIntent pending = PendingIntent.getBroadcast(context, 11 + i, retry,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            alarms.set(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + HOME_RETRY_DELAYS_MS[i], pending);
        }
    }
}
