package com.debloattv.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Which app owns the Home key, and how to change it.
 *
 * <p>There is no public API for "become the default Home" on Android 5-7. The supported vocabulary
 * is the Home intent resolver ({@code android.settings.HOME_SETTINGS}) and, on newer builds,
 * {@code cmd package set-home-activity}. Fire OS additionally ignores third-party Home apps at the
 * resolver level, and its shell refuses {@code pm disable-user}; both refusals are reported raw
 * instead of being papered over.</p>
 */
public final class SystemHome {

    public static final String SELF_PACKAGE = "com.debloattv.app";
    public static final String SELF_COMPONENT = SELF_PACKAGE + "/" + SELF_PACKAGE + ".HomeActivity";

    /** One app that declares itself a Home app. */
    public static final class App {
        public final String label;
        public final String packageName;
        public final String component;
        public final boolean self;

        App(String label, String packageName, String component, boolean self) {
            this.label = label;
            this.packageName = packageName;
            this.component = component;
            this.self = self;
        }
    }

    private SystemHome() {
    }

    private static Intent homeIntent() {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_HOME);
        return intent;
    }

    /** Every app that answers the Home key on this firmware, ours included. */
    public static List<App> homes(Context context) {
        PackageManager pm = context.getPackageManager();
        List<App> apps = new ArrayList<App>();
        for (ResolveInfo info : pm.queryIntentActivities(homeIntent(), 0)) {
            if (info.activityInfo == null) {
                continue;
            }
            String pkg = info.activityInfo.packageName;
            String name = String.valueOf(info.loadLabel(pm));
            String component = pkg + "/" + info.activityInfo.name;
            apps.add(new App(name, pkg, component, SELF_PACKAGE.equals(pkg)));
        }
        return apps;
    }

    /** The activity the Home key would open right now, as a flattened component string. */
    public static String current(Context context) {
        try {
            ResolveInfo info = context.getPackageManager().resolveActivity(homeIntent(), 0);
            if (info != null && info.activityInfo != null) {
                return info.activityInfo.packageName + "/" + info.activityInfo.name;
            }
        } catch (Throwable ignored) {
        }
        return "unknown";
    }

    /** The firmware's own launcher: the best-known package name first, else the first non-self. */
    public static App stock(Context context) {
        List<App> apps = homes(context);
        String[] known = {
                "com.amazon.tv.launcher",              // Fire TV
                "com.google.android.tvlauncher",       // Android TV 7+
                "com.google.android.apps.tv.launcherx",// Google TV
                "com.android.tv.launcher"              // older Android TV
        };
        for (String pkg : known) {
            for (App app : apps) {
                if (pkg.equals(app.packageName)) {
                    return app;
                }
            }
        }
        for (App app : apps) {
            if (!app.self) {
                return app;
            }
        }
        return null;
    }

    /**
     * Asks the package manager to make {@code component} the Home app. This is the same call the
     * Settings "Home app" chooser makes; it needs the shell only because there is no app-level API.
     * Returns the raw output of every attempt, so a refusal is visible instead of swallowed.
     */
    public static String setHome(Shell shell, String component) {
        if (!shell.available()) {
            return "No root or adb shell access, so the Home app cannot be changed from the app.\n"
                    + shell.error;
        }
        StringBuilder out = new StringBuilder();
        String[] commands = {
                "cmd package set-home-activity " + component,
                "pm set-home-activity " + component
        };
        for (String command : commands) {
            String result = shell.run(command);
            out.append("$ ").append(command).append('\n')
                    .append(result == null ? "(no output)" : result.trim()).append('\n');
            String lower = result == null ? "" : result.toLowerCase(java.util.Locale.US);
            if (!lower.contains("unknown") && !lower.contains("not found")
                    && !lower.contains("error") && !lower.contains("exception")) {
                break;
            }
        }
        return out.toString();
    }

    /** Disables the stock launcher package; the caller must confirm and record it for Restore. */
    public static String disable(Shell shell, String packageName) {
        if (!shell.available()) {
            return "No shell access.\n" + shell.error;
        }
        String result = shell.run("pm disable-user --user 0 " + packageName);
        String disabled = shell.run("pm list packages -d");
        boolean gone = disabled != null && disabled.contains("package:" + packageName);
        return "$ pm disable-user --user 0 " + packageName + "\n" + result
                + (gone ? "\nDisabled: present in `pm list packages -d`."
                        : "\nNot disabled: `pm list packages -d` does not list it.");
    }

    public static String enable(Shell shell, String packageName) {
        if (!shell.available()) {
            return "No shell access.\n" + shell.error;
        }
        return "$ pm enable " + packageName + "\n" + shell.run("pm enable " + packageName);
    }
}
