package com.debloattv.app;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Puts everything back: pm enable for the recorded packages, and the original animation scales. */
public class RestoreActivity extends Activity {

    private TextView list;
    private TextView log;
    private Button restoreButton;
    private Store store;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);

        LinearLayout root = Ui.screen(this, "Restore",
                "Only what this app disabled is listed here. Nothing is uninstalled, ever.");
        list = Ui.text(this, root, "", Ui.TEXT, 13);
        if (Capabilities.packageControlUnavailable()) {
            Ui.text(this, root,
                    "This firmware never allowed DeBloatTV to disable a package, so this list stays "
                            + "empty. Animation restore below still runs on the shell's own settings.",
                    Ui.MUTED, 12);
        }
        log = Ui.log(this, root);

        LinearLayout row = Ui.row(this, root);
        restoreButton = Ui.button(this, row, "Re-enable all", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restoreAll();
            }
        });
        Ui.button(this, row, "Restore animations", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restoreAnimations();
            }
        });
        Ui.button(this, row, "Clear this list", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                store.clearApplied();
                renderList();
                append("List cleared. Packages that are still disabled stay disabled on the device.");
            }
        });

        Ui.section(this, root, "Home screen appearance");
        Ui.text(this, root,
                "These undo the clean-home customisations. Nothing here touches packages or the "
                        + "telemetry sinkhole.",
                Ui.MUTED, 12);
        LinearLayout homeRow = Ui.row(this, root);
        Ui.button(this, homeRow, "Reset home appearance", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                store.resetHome();
                Wallpapers.clear(RestoreActivity.this);
                android.util.Log.i("DebloatTV", "restore: home appearance reset");
                append("Home appearance reset: colours, wallpaper, rotation and name are back to "
                        + "defaults.");
            }
        });
        Ui.button(this, homeRow, "Reset widgets", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                store.resetWidgets();
                android.util.Log.i("DebloatTV", "restore: widgets reset");
                append("Widgets reset: clock and weather on, every stats widget off.");
            }
        });
        Ui.button(this, homeRow, "Clear wallpaper", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Wallpapers.clear(RestoreActivity.this);
                store.setCurrentPicture("", 0);
                append("Wallpaper picture removed; the background colour is used.");
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderList();
    }

    private void renderList() {
        Set<String> applied = store.applied();
        if (applied.isEmpty()) {
            list.setText("Nothing was disabled by this app (or the list was cleared).");
            restoreButton.setEnabled(false);
            return;
        }
        StringBuilder builder = new StringBuilder();
        for (String pkg : applied) {
            builder.append("• ").append(pkg).append('\n');
        }
        list.setText(builder.toString().trim());
        restoreButton.setEnabled(true);
    }

    private void append(final String text) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                log.setText(log.getText() + "\n" + text);
            }
        });
    }

    private void restoreAll() {
        final List<String> packages = new ArrayList<String>(store.applied());
        if (packages.isEmpty()) {
            append("Nothing to restore.");
            return;
        }
        append("\n— restoring " + packages.size() + " package(s) —");
        restoreButton.setEnabled(false);

        new Thread(new Runnable() {
            @Override
            public void run() {
                Shell shell = Access.get(RestoreActivity.this, new Adb.Log() {
                    @Override
                    public void line(String text) {
                        append(text);
                    }
                });
                if (!shell.available()) {
                    append(shell.error);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            restoreButton.setEnabled(true);
                        }
                    });
                    return;
                }

                String disabled = shell.run("pm list packages -d");
                for (String pkg : packages) {
                    if (disabled != null && disabled.contains("package:" + pkg)) {
                        shell.run("pm enable " + pkg);
                    } else {
                        append("not disabled on device: " + pkg);
                    }
                }

                String after = shell.run("pm list packages -d");
                int remaining = 0;
                for (String pkg : packages) {
                    if (after != null && after.contains("package:" + pkg)) {
                        remaining++;
                        append("still disabled: " + pkg);
                    } else {
                        store.markRestored(pkg);
                    }
                }
                append("restored " + (packages.size() - remaining) + "/" + packages.size());
                if (remaining > 0) {
                    append("Some packages did not re-enable. A reboot usually fixes it; if not, the "
                            + "firmware has removed them from the enable path.");
                }
                store.writeReport("restore", "restored=" + (packages.size() - remaining)
                        + " remaining=" + remaining);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        renderList();
                        restoreButton.setEnabled(true);
                    }
                });
            }
        }).start();
    }

    private void restoreAnimations() {
        append("\n— restoring animation scales —");
        new Thread(new Runnable() {
            @Override
            public void run() {
                Shell shell = Access.get(RestoreActivity.this, new Adb.Log() {
                    @Override
                    public void line(String text) {
                        append(text);
                    }
                });
                if (!shell.available()) {
                    append(shell.error);
                    return;
                }
                String[] keys = {"window_animation_scale", "transition_animation_scale",
                        "animator_duration_scale"};
                for (String key : keys) {
                    int value = store.animationBackup(key);
                    if (value < 0) {
                        value = 1;
                    }
                    shell.run("settings put global " + key + " " + value);
                    append(key + " -> " + value);
                }
                store.clearAnimationBackup();
            }
        }).start();
    }
}
