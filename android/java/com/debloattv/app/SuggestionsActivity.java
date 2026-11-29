package com.debloattv.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Two suggestions the app can make without guessing:
 *
 * <ul>
 *   <li>a built-in list of TV bloatware, filtered to what is actually installed here, which can be
 *       disabled (reversibly, through {@link Shell}) or removed for good with the command shown on
 *       screen — the app itself never uninstalls anything;</li>
 *   <li>what is using RAM right now, read from the firmware's own {@code dumpsys meminfo}, so the
 *       list reflects this box instead of a guess.</li>
 * </ul>
 */
public class SuggestionsActivity extends Activity {

    private static final int RAM_ROWS = 10;

    private final List<CheckBox> boxes = new ArrayList<CheckBox>();
    private TextView log;
    private TextView bloatSummary;
    private TextView ramSummary;
    private LinearLayout ramList;
    private Button disableButton;
    private Button showAllButton;
    private boolean showAll;
    private Store store;
    private final android.os.Handler handler = new android.os.Handler();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);

        LinearLayout root = Ui.screen(this, "Bloat & memory",
                "A built-in list of what TV boxes and Fire TV sticks usually carry, plus what is "
                        + "using memory right now. Nothing is ever uninstalled.");

        final boolean packageControlBlocked = Capabilities.packageControlUnavailable();
        if (packageControlBlocked) {
            TextView warning = Ui.text(this, root, Capabilities.packageControlMessage(),
                    0xFFFFC46B, 12);
            warning.setBackgroundResource(R.drawable.row_bg);
            int pad = Ui.dp(this, 16);
            warning.setPadding(pad, pad, pad, pad);
        }

        Ui.section(this, root, "Suggested bloatware on this device");
        bloatSummary = Ui.text(this, root, "", Ui.MUTED, 12);
        final LinearLayout bloatList = new LinearLayout(this);
        bloatList.setOrientation(LinearLayout.VERTICAL);
        root.addView(bloatList);
        renderBloat(bloatList, packageControlBlocked);

        LinearLayout actions = Ui.row(this, root);
        disableButton = Ui.button(this, actions, "Disable selected", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                disableSelected();
            }
        });
        showAllButton = Ui.button(this, actions, "Show every known entry", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAll = !showAll;
                showAllButton.setText(showAll ? "Show only installed" : "Show every known entry");
                renderBloat(bloatList, packageControlBlocked);
            }
        });
        Ui.button(this, actions, "Restore", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(SuggestionsActivity.this, RestoreActivity.class));
            }
        });
        if (packageControlBlocked) {
            disableButton.setEnabled(false);
            disableButton.setText("Package control unavailable here");
            disableButton.setAlpha(0.5f);
        }

        Ui.section(this, root, "Removing one for good");
        Ui.text(this, root,
                "This app disables packages, which is instant and reversible from Restore. To remove "
                        + "one permanently, run this from a computer with adb (replace the package):\n\n"
                        + "adb shell pm uninstall --user 0 com.example.app\n\n"
                        + "Then reinstall it from the store if you change your mind. Never do this to "
                        + "the launcher, the Appstore, Play services or anything you cannot identify; "
                        + "this list deliberately contains none of those.",
                Ui.MUTED, 12);

        Ui.section(this, root, "Memory right now");
        ramSummary = Ui.text(this, root, "", Ui.MUTED, 12);
        ramList = new LinearLayout(this);
        ramList.setOrientation(LinearLayout.VERTICAL);
        root.addView(ramList);
        LinearLayout ramRow = Ui.row(this, root);
        Ui.button(this, ramRow, "Refresh memory", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadMemory();
            }
        });
        Ui.text(this, root,
                "Read from the firmware's own dumpsys meminfo, so these are real per-process totals. "
                        + "An app that sits high is not always broken: the launcher and the player "
                        + "you are using are supposed to be there. High numbers after you closed "
                        + "everything are the ones worth acting on.",
                Ui.MUTED, 12);

        log = Ui.log(this, root);
        append("Ready. " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                + ", Android " + android.os.Build.VERSION.RELEASE
                + " (SDK " + android.os.Build.VERSION.SDK_INT + ").");
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadMemory();
    }

    @Override
    protected void onPause() {
        handler.removeCallbacksAndMessages(null);
        super.onPause();
    }

    // ---------------------------------------------------------------- bloat list

    private void renderBloat(LinearLayout list, boolean packageControlBlocked) {
        list.removeAllViews();
        boxes.clear();
        List<Suggestions.Bloat> installed = Suggestions.installed(this);
        List<Suggestions.Bloat> shown = new ArrayList<Suggestions.Bloat>();
        if (showAll) {
            for (Suggestions.Bloat bloat : Suggestions.all()) {
                if (!Catalog.isProtected(bloat.pkg)) {
                    shown.add(bloat);
                }
            }
        } else {
            shown.addAll(installed);
        }

        bloatSummary.setText(installed.size() + " of " + Suggestions.all().size()
                + " known entries are installed on this device. "
                + (showAll ? "Showing every known entry; only the tickable ones are installed."
                : "Tick the ones you do not use, then press Disable selected."));

        if (shown.isEmpty()) {
            Ui.text(this, list, installed.isEmpty()
                    ? "None of the known packages were found here. This box either does not carry them "
                    + "or names them differently; the memory list below is the place to look."
                    : "Nothing to show.", Ui.MUTED, 12);
        }

        String group = null;
        for (Suggestions.Bloat bloat : shown) {
            boolean isInstalled = Suggestions.isInstalled(this, bloat.pkg);
            if (!bloat.group.equals(group)) {
                group = bloat.group;
                Ui.section(this, list, group);
            }
            String risk = bloat.risk == Suggestions.SAFE ? "safe" : "only if unused";
            String detail = bloat.pkg + " — " + bloat.note + "  [" + risk + "]";
            if (!isInstalled) {
                detail = "not installed — " + bloat.pkg + " — " + bloat.note;
            }
            CheckBox box = Ui.check(this, list, bloat.name, detail,
                    isInstalled && store.packageSelected(bloat.pkg, false));
            box.setTag(bloat.pkg);
            box.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton button, boolean checked) {
                    String pkg = (String) button.getTag();
                    if (pkg != null) {
                        store.setPackageSelected(pkg, checked);
                    }
                }
            });
            if (!isInstalled || packageControlBlocked) {
                box.setEnabled(false);
                box.setAlpha(isInstalled ? 0.45f : 0.35f);
                if (!isInstalled) {
                    box.setChecked(false);
                }
            } else {
                boxes.add(box);
            }
        }
    }

    private void disableSelected() {
        if (Capabilities.packageControlUnavailable()) {
            append(Capabilities.packageControlMessage());
            return;
        }
        final List<String> selected = new ArrayList<String>();
        for (CheckBox box : boxes) {
            if (box.isChecked()) {
                selected.add((String) box.getTag());
            }
        }
        if (selected.isEmpty()) {
            append("Nothing selected. Tick a suggestion first.");
            return;
        }
        disableButton.setEnabled(false);
        append("\n— disabling " + selected.size() + " package(s) —");

        new Thread(new Runnable() {
            @Override
            public void run() {
                Shell shell = Access.get(SuggestionsActivity.this, new Adb.Log() {
                    @Override
                    public void line(String text) {
                        append(text);
                    }
                }, true);
                if (!shell.available()) {
                    append(shell.error == null ? "No privileged access." : shell.error);
                    append("Disabling needs root or a working self-ADB connection. The adb "
                            + "uninstall command above works from a computer without either.");
                    enableDisable();
                    return;
                }

                Set<String> disabled = disabledPackages(shell);
                int refused = 0;
                String firmwareError = null;
                for (String pkg : selected) {
                    if (Catalog.isProtected(pkg)) {
                        append("skip (protected): " + pkg);
                        continue;
                    }
                    if (disabled.contains(pkg)) {
                        append("already disabled: " + pkg);
                        continue;
                    }
                    String[] commands = {"pm disable-user --user 0 " + pkg, "pm disable " + pkg};
                    boolean accepted = false;
                    for (String command : commands) {
                        String output = shell.run(command);
                        String first = firstLine(output);
                        if (isError(first)) {
                            firmwareError = first;
                            append("refused (" + command + "): " + first);
                        } else {
                            append("executed: " + command);
                            accepted = true;
                            break;
                        }
                    }
                    if (!accepted) {
                        refused++;
                    }
                }

                Set<String> after = disabledPackages(shell);
                int confirmed = 0;
                for (String pkg : selected) {
                    if (after.contains(pkg)) {
                        store.markApplied(pkg);
                        confirmed++;
                    }
                }
                append("confirmed disabled: " + confirmed + " of " + selected.size()
                        + (refused > 0 ? " · refused: " + refused : ""));
                if (confirmed == 0 && firmwareError != null) {
                    append("Device said: " + firmwareError);
                }
                append("Restore re-enables everything this app disabled.");
                store.writeReport("suggestions",
                        "requested=" + selected.size() + " confirmed=" + confirmed
                                + " refused=" + refused + "\n\n" + join(selected));
                enableDisable();
            }
        }).start();
    }

    private void enableDisable() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                disableButton.setEnabled(!Capabilities.packageControlUnavailable());
                // Reflect what the device now reports rather than leaving stale ticks.
                for (CheckBox box : boxes) {
                    String pkg = (String) box.getTag();
                    if (pkg != null && store.applied().contains(pkg)) {
                        box.setChecked(false);
                        store.setPackageSelected(pkg, false);
                    }
                }
            }
        });
    }

    // ---------------------------------------------------------------- memory

    private void loadMemory() {
        ramSummary.setText("Reading memory…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final long total = Meminfo.read("MemTotal:");
                final long available = Meminfo.read("MemAvailable:");
                final String summaryBase = total <= 0 ? ""
                        : "Total " + Suggestions.memory(total)
                        + (available > 0 ? " · available " + Suggestions.memory(available)
                        + " · used " + Suggestions.memory(total - available) : "");

                Shell shell = Access.get(SuggestionsActivity.this, new Adb.Log() {
                    @Override
                    public void line(String text) {
                        android.util.Log.i("DebloatTV", "memory: " + text);
                    }
                }, false);
                final boolean hasShell = shell.available();
                final String dump = hasShell ? shell.run("dumpsys meminfo") : null;
                final String note = hasShell ? null
                        : "Per-app totals need a shell (root or self-ADB). "
                        + "The system-wide figures above still work.";

                final List<Meminfo.RamUser> users = Meminfo.parse(dump, RAM_ROWS);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        ramList.removeAllViews();
                        String summary = summaryBase.length() == 0 ? "" : summaryBase + "\n";
                        if (users.isEmpty()) {
                            ramSummary.setText(summary + (note != null ? note
                                    : "The firmware's dumpsys meminfo did not report per-process "
                                    + "totals this time."));
                            return;
                        }
                        ramSummary.setText(summary + "Largest processes first, in MB of PSS.");
                        for (Meminfo.RamUser user : users) {
                            String label = Suggestions.labelOf(SuggestionsActivity.this,
                                    user.process);
                            String name = label.equals(user.process) ? "" : " · " + user.process;
                            Ui.text(SuggestionsActivity.this, ramList,
                                    Suggestions.memory(user.pssKb) + "   " + label + name,
                                    Ui.TEXT, 13);
                        }
                        android.util.Log.i("DebloatTV", "memory: " + users.size()
                                + " processes, top " + Suggestions.memory(users.get(0).pssKb));
                    }
                });
            }
        }, "dtv-memory").start();
    }

    // ---------------------------------------------------------------- helpers

    private void append(final String text) {
        android.util.Log.i("DebloatTV", "suggestions: " + text);
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                log.setText(log.getText() + "\n" + text);
            }
        });
    }

    private static Set<String> disabledPackages(Shell shell) {
        Set<String> set = new HashSet<String>();
        String out = shell.run("pm list packages -d");
        for (String line : Store.lines(out)) {
            if (line.startsWith("package:")) {
                set.add(line.substring("package:".length()).trim());
            }
        }
        return set;
    }

    private static boolean isError(String line) {
        String lower = line.toLowerCase(java.util.Locale.US);
        return lower.contains("error") || lower.contains("exception") || lower.contains("denied")
                || lower.contains("operation not allowed");
    }

    private static String firstLine(String text) {
        if (text == null) {
            return "";
        }
        for (String line : text.split("\n")) {
            String clean = line.replace("\r", "").trim();
            if (clean.length() > 0) {
                return clean;
            }
        }
        return "";
    }

    private static String join(List<String> values) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            builder.append(value).append('\n');
        }
        return builder.toString().trim();
    }
}
