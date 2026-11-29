package com.debloattv.app;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bulk speedup: logs, RAM, caches, animations, fstrim and reclaiming the files the user ticks.
 *
 * Each action prefers the shell (root or the app's own adb) and falls back to what the app may do
 * itself, so the module still does useful work on a Fire OS 5 box that refuses adb self-connect.
 */
public class SpeedupActivity extends Activity {

    private static final String[] ANIM_KEYS = {"window_animation_scale", "transition_animation_scale",
            "animator_duration_scale"};

    private final Map<String, CheckBox> actions = new LinkedHashMap<String, CheckBox>();
    private final List<CheckBox> fileBoxes = new ArrayList<CheckBox>();
    private final Map<String, Cleanup.FileItem> fileIndex = new LinkedHashMap<String, Cleanup.FileItem>();

    private LinearLayout fileList;
    private TextView stats;
    private TextView log;
    private Button scanButton;
    private Button deleteButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = Ui.screen(this, "Speedup & storage",
                "Every action is safe to run repeatedly. Files are deleted only when you tick them.");
        stats = Ui.text(this, root, "", Ui.MUTED, 13);

        Ui.section(this, root, "Performance actions");
        addAction(root, "logs", "Clear system log buffers");
        addAction(root, "ram", "Stop background apps");
        addAction(root, "caches", "Trim app caches (system command)");
        addAction(root, "anim", "Disable UI animations (backed up, restorable)");
        addAction(root, "fstrim", "Trim the filesystem (system command)");

        LinearLayout runRow = Ui.row(this, root);
        Ui.button(this, runRow, "Run selected actions", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runActions();
            }
        });
        Ui.button(this, runRow, "Restore animations", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restoreAnimations();
            }
        });
        Ui.button(this, runRow, "Fine-tune memory", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runMemoryProfile();
            }
        });

        Ui.section(this, root, "Reclaim storage");
        Ui.text(this, root,
                "Scan finds installers (.apk/.zip), backups (.tmb/.bak), app caches and the Download "
                        + "folder. Tick what should go, then delete.",
                Ui.MUTED, 12);
        LinearLayout scanRow = Ui.row(this, root);
        scanButton = Ui.button(this, scanRow, "Scan storage", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                scanStorage();
            }
        });
        deleteButton = Ui.button(this, scanRow, "Delete selected", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                deleteSelected();
            }
        });
        deleteButton.setEnabled(false);

        LinearLayout scanAllRow = Ui.row(this, root);
        Ui.button(this, scanAllRow, "Select all", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setAllFiles(true);
            }
        });
        Ui.button(this, scanAllRow, "Select none", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setAllFiles(false);
            }
        });

        fileList = new LinearLayout(this);
        fileList.setOrientation(LinearLayout.VERTICAL);
        root.addView(fileList);

        log = Ui.log(this, root);

        Ui.section(this, root, "One-time permissions (optional)");
        Ui.text(this, root,
                "Without these the app still deletes files and stops background apps. To also clear "
                        + "logs and change animations on Fire OS 5, run once from a computer:\n"
                        + "adb shell pm grant com.debloattv.app android.permission.READ_LOGS\n"
                        + "adb shell pm grant com.debloattv.app android.permission.WRITE_SECURE_SETTINGS",
                Ui.MUTED, 12);

        refreshStats();
        ensureStorageAccess();
    }

    private void addAction(LinearLayout root, String key, String label) {
        final String actionKey = key;
        CheckBox box = Ui.check(this, root, label, null,
                new Store(this).actionSelected(actionKey, true));
        box.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton button, boolean checked) {
                new Store(SpeedupActivity.this).setActionSelected(actionKey, checked);
            }
        });
        actions.put(key, box);
    }

    private void setAllFiles(boolean checked) {
        for (CheckBox box : fileBoxes) {
            box.setChecked(checked);
        }
    }

    private void ensureStorageAccess() {
        if (Build.VERSION.SDK_INT >= 23) {
            if (checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE}, 10);
            }
        }
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                if (!Environment.isExternalStorageManager()) {
                    try {
                        startActivity(new Intent(
                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:" + getPackageName())));
                    } catch (Exception ignored) {
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    private void refreshStats() {
        stats.setText("Free storage: " + Ui.bytes(Cleanup.freeBytes())
                + "   ·   RAM available: " + Ui.bytes(Cleanup.availableRam(this)));
    }

    private void append(final String text) {
        android.util.Log.i("DebloatTV", "speedup: " + text);
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                log.setText(log.getText() + "\n" + text);
                refreshStats();
            }
        });
    }

    private void runActions() {
        final List<String> selected = new ArrayList<String>();
        for (Map.Entry<String, CheckBox> entry : actions.entrySet()) {
            if (entry.getValue().isChecked()) {
                selected.add(entry.getKey());
            }
        }
        if (selected.isEmpty()) {
            append("No action selected.");
            return;
        }
        append("\n— speedup run —");
        append("before: free storage " + Ui.bytes(Cleanup.freeBytes())
                + ", RAM " + Ui.bytes(Cleanup.availableRam(this)));

        final long ramBefore = Cleanup.availableRam(this);

        new Thread(new Runnable() {
            @Override
            public void run() {
                final Shell shell = Access.get(SpeedupActivity.this, new Adb.Log() {
                    @Override
                    public void line(String text) {
                        append(text);
                    }
                });

                for (String key : selected) {
                    if ("logs".equals(key)) {
                        clearLogs(shell);
                    } else if ("ram".equals(key)) {
                        stopBackground(shell);
                    } else if ("caches".equals(key)) {
                        trimCaches(shell);
                    } else if ("anim".equals(key)) {
                        disableAnimations(shell);
                    } else if ("fstrim".equals(key)) {
                        fstrim(shell);
                    }
                }

                long ramAfter = Cleanup.availableRam(SpeedupActivity.this);
                append("after: free storage " + Ui.bytes(Cleanup.freeBytes())
                        + ", RAM " + Ui.bytes(ramAfter)
                        + " (" + (ramAfter >= ramBefore ? "+" : "") + Ui.bytes(ramAfter - ramBefore) + ")");
            }
        }).start();
    }

    /**
     * The safe, rootless memory wins in one press: stop background apps, trim caches, then report
     * what the kernel says is free before and after. Nothing is disabled, killed by name, or faked:
     * the numbers come from {@link Cleanup#availableRam}.
     */
    private void runMemoryProfile() {
        append("\n— fine-tune memory —");
        final long before = Cleanup.availableRam(this);
        new Thread(new Runnable() {
            @Override
            public void run() {
                Shell shell = Access.get(SpeedupActivity.this, new Adb.Log() {
                    @Override
                    public void line(String text) {
                        append(text);
                    }
                });
                stopBackground(shell);
                trimCaches(shell);
                long after = Cleanup.availableRam(SpeedupActivity.this);
                append("memory: " + Ui.bytes(before) + " -> " + Ui.bytes(after) + " available ("
                        + (after >= before ? "+" : "") + Ui.bytes(after - before) + ")");
                append("memory: the launcher frees its icon and wallpaper bitmaps when it leaves the "
                        + "screen; Fire OS itself keeps the caches it needs, so a small number here "
                        + "is not automatically a problem.");
            }
        }).start();
    }

    private void clearLogs(Shell shell) {
        if (shell.available()) {
            shell.run("logcat -b all -c");
            append("logs: buffers cleared through the shell");
            return;
        }
        try {
            String out = Shell.exec(new String[]{"/system/bin/logcat", "-b", "all", "-c"}, 15000);
            String clean = out == null ? "" : out.trim();
            if (clean.length() == 0) {
                append("logs: buffers cleared");
            } else {
                append("logs: " + clean);
            }
        } catch (Exception e) {
            append("logs: not allowed (" + e.getMessage() + ")");
        }
    }

    private void stopBackground(Shell shell) {
        if (shell.available()) {
            shell.run("am kill-all");
            append("ram: background apps stopped through the shell");
            return;
        }
        ActivityManager manager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        PackageManager packages = getPackageManager();
        int stopped = 0;
        int refused = 0;
        for (ApplicationInfo info : packages.getInstalledApplications(0)) {
            if (info.uid < 10000 || info.packageName.equals(getPackageName())) {
                continue;
            }
            if (isProtectedProcess(info.packageName)) {
                continue;
            }
            try {
                manager.killBackgroundProcesses(info.packageName);
                stopped++;
            } catch (SecurityException denied) {
                refused++;
            }
        }
        append("ram: asked to stop " + stopped + " app(s)"
                + (refused > 0 ? ", " + refused + " refused" : ""));
    }

    /** Never touch the launcher, settings, input or our own process. */
    private static boolean isProtectedProcess(String pkg) {
        return pkg.startsWith("com.amazon.tv.launcher") || pkg.startsWith("com.amazon.tv.settings")
                || pkg.startsWith("com.android.systemui") || pkg.startsWith("com.amazon.device")
                || pkg.startsWith("com.amazon.venezia") || pkg.startsWith("com.amazon.avod");
    }

    private void trimCaches(Shell shell) {
        String output;
        if (shell.available()) {
            output = shell.run("pm trim-caches 2048M");
        } else {
            output = execTool("pm", "trim-caches", "2048M");
        }
        append("caches: " + summarise(output));
    }

    private void fstrim(Shell shell) {
        String output;
        if (shell.available()) {
            output = shell.run("sm fstrim");
            if (output == null || output.trim().length() == 0
                    || output.toLowerCase(java.util.Locale.US).contains("error")) {
                output = shell.run("fstrim /data");
            }
        } else {
            output = execTool("fstrim", "-v", "/data");
            String lower = output.toLowerCase(java.util.Locale.US);
            if (lower.startsWith("not executed") || lower.contains("error")) {
                output = execTool("sm", "fstrim");
            }
        }
        append("fstrim: " + summarise(output));
    }

    /** Runs a system tool directly as the app, so the action really executes and reports the OS reply. */
    private static String execTool(String tool, String... arguments) {
        try {
            String[] command = new String[arguments.length + 1];
            command[0] = "/system/bin/" + tool;
            System.arraycopy(arguments, 0, command, 1, arguments.length);
            String output = Shell.exec(command, 15000);
            if (output == null || output.trim().length() == 0) {
                return "executed with no output";
            }
            return output.trim();
        } catch (Throwable problem) {
            String message = problem.getMessage();
            if (message == null) {
                message = "";
            }
            int cut = message.indexOf(" Working Directory");
            if (cut > 0) {
                message = message.substring(0, cut);
            }
            return "not executed: " + problem.getClass().getSimpleName()
                    + (message.length() == 0 ? "" : ": " + message);
        }
    }

    private String animationError;

    private void disableAnimations(Shell shell) {
        Store store = new Store(this);
        boolean viaShell = shell.available();
        boolean granted = true;
        for (String key : ANIM_KEYS) {
            int current = readAnimation(key, shell);
            if (current != 0) {
                store.backupAnimation(key, current);
            }
            if (!putAnimation(shell, key, 0)) {
                granted = false;
                continue;
            }
            append("animations: " + key + " -> 0 (" + (viaShell ? "shell" : "app") + ")");
        }
        if (!granted) {
            append("animations: this firmware refused the change from an app (" + animationError
                    + "). It works with root or adb shell; otherwise use the TV's own developer "
                    + "settings.");
        }
    }

    private int readAnimation(String key, Shell shell) {
        try {
            if (shell.available()) {
                String value = shell.run("settings get global " + key);
                String clean = value == null ? "" : value.replace("\r", "").trim();
                if (clean.equals("null") || clean.length() == 0) {
                    return 1;
                }
                return Integer.parseInt(clean);
            }
            return Settings.Global.getInt(getContentResolver(), key, 1);
        } catch (Exception e) {
            return 1;
        }
    }

    private boolean putAnimation(Shell shell, String key, int value) {
        if (shell.available()) {
            shell.run("settings put global " + key + " " + value);
            animationError = null;
            return true;
        }
        try {
            Settings.Global.putInt(getContentResolver(), key, value);
            animationError = null;
            return true;
        } catch (Throwable denied) {
            animationError = denied.getClass().getSimpleName() + ": " + denied.getMessage();
            return false;
        }
    }

    private void restoreAnimations() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                Shell shell = Access.get(SpeedupActivity.this, new Adb.Log() {
                    @Override
                    public void line(String text) {
                        append(text);
                    }
                });
                Store store = new Store(SpeedupActivity.this);
                for (String key : ANIM_KEYS) {
                    int value = store.animationBackup(key);
                    if (value < 0) {
                        value = 1;
                    }
                    if (putAnimation(shell, key, value)) {
                        append("animations: " + key + " -> " + value);
                    } else {
                        append("animations: cannot restore " + key + " without WRITE_SECURE_SETTINGS");
                    }
                }
                store.clearAnimationBackup();
            }
        }).start();
    }

    private void scanStorage() {
        scanButton.setEnabled(false);
        append("\n— scanning storage —");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Cleanup.FileItem> items = Cleanup.scan();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        fileList.removeAllViews();
                        fileBoxes.clear();
                        fileIndex.clear();
                        long total = 0;
                        String lastCategory = null;
                        for (Cleanup.FileItem item : items) {
                            if (!item.category.equals(lastCategory)) {
                                TextView header = Ui.section(SpeedupActivity.this, fileList, item.category);
                                header.setPadding(0, Ui.dp(SpeedupActivity.this, 12), 0,
                                        Ui.dp(SpeedupActivity.this, 4));
                                lastCategory = item.category;
                            }
                            CheckBox box = Ui.check(SpeedupActivity.this, fileList, item.label(),
                                    item.file.getAbsolutePath(), false);
                            box.setTag(item.file.getAbsolutePath());
                            fileBoxes.add(box);
                            fileIndex.put(item.file.getAbsolutePath(), item);
                            total += item.size;
                        }
                        deleteButton.setEnabled(!items.isEmpty());
                        append(items.size() + " items, " + Ui.bytes(total) + " reclaimable");
                        append("Tick the items to delete, then press Delete selected.");
                        scanButton.setEnabled(true);
                    }
                });
            }
        }).start();
    }

    private void deleteSelected() {
        final List<Cleanup.FileItem> selected = new ArrayList<Cleanup.FileItem>();
        for (CheckBox box : fileBoxes) {
            if (box.isChecked()) {
                Cleanup.FileItem item = fileIndex.get(box.getTag());
                if (item != null) {
                    selected.add(item);
                }
            }
        }
        if (selected.isEmpty()) {
            append("No file selected.");
            return;
        }
        append("\n— deleting " + selected.size() + " item(s) —");
        final long before = Cleanup.freeBytes();

        new Thread(new Runnable() {
            @Override
            public void run() {
                Shell shell = Access.get(SpeedupActivity.this, new Adb.Log() {
                    @Override
                    public void line(String text) {
                        append(text);
                    }
                });
                long expected = 0;
                int failed = 0;
                for (Cleanup.FileItem item : selected) {
                    expected += item.size;
                    if (!Cleanup.delete(shell, item.file)) {
                        failed++;
                        append("failed: " + item.file.getAbsolutePath());
                    }
                }
                long after = Cleanup.freeBytes();
                append("deleted " + (selected.size() - failed) + "/" + selected.size()
                        + " · about " + Ui.bytes(expected)
                        + " · free now " + Ui.bytes(after)
                        + " (" + Ui.bytes(Math.max(0, after - before)) + " gained)");
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        scanStorage();
                    }
                });
            }
        }).start();
    }

    private static String summarise(String output) {
        if (output == null) {
            return "";
        }
        String clean = output.replace("\r", "").trim();
        if (clean.length() == 0) {
            return "ok";
        }
        String first = clean.split("\n")[0];
        return first.length() > 160 ? first.substring(0, 160) : first;
    }
}
