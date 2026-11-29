package com.debloattv.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * Home app and boot-appearance control, with the firmware's answer in plain text.
 *
 * <p>Three things live here:</p>
 * <ul>
 *   <li><b>Home app</b> — which app owns the Home key, the firmware's Home picker, and a direct
 *       {@code set-home-activity} request when a shell is available;</li>
 *   <li><b>Stock launcher</b> — disable/enable it, the step that stops it from drawing over the
 *       clean home at boot on firmware that permits package control;</li>
 *   <li><b>Boot logo</b> — a link to {@link BootLogoActivity}, because that is a flash write and
 *       deserves its own screen and warnings.</li>
 * </ul>
 */
public class SystemActivity extends Activity {

    private Store store;
    private Shell shell;
    private TextView status;
    private TextView current;
    private TextView log;
    private LinearLayout homeList;
    private LinearLayout stockBox;
    private SystemHome.App stock;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);

        LinearLayout root = Ui.screen(this, "System home & boot",
                "Choose the launcher this TV starts with, and what it draws while booting.");

        Ui.text(this, root, Capabilities.platformLine(), Ui.MUTED, 12);
        status = Ui.text(this, root, "Opening a shell…", Ui.MUTED, 13);

        Ui.section(this, root, "Home app");
        current = Ui.text(this, root, "Current Home: checking…", Ui.TEXT, 14);
        Ui.text(this, root,
                "On Android TV and Google TV this picker is the supported way to make DeBloatTV the "
                        + "Home app; the firmware then starts it on every press of Home and at boot. "
                        + "Fire OS does not offer third-party Home apps at the resolver level: the "
                        + "clean home is opened by the app and after every restart, not by the Home "
                        + "key.",
                Ui.MUTED, 12);
        homeList = new LinearLayout(this);
        homeList.setOrientation(LinearLayout.VERTICAL);
        root.addView(homeList);

        LinearLayout pickerRow = Ui.row(this, root);
        Ui.button(this, pickerRow, "Open Home settings", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openHomePicker();
            }
        });
        Ui.button(this, pickerRow, "Open system launcher", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openStock();
            }
        });

        Ui.section(this, root, "Stock launcher");
        stockBox = new LinearLayout(this);
        stockBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(stockBox);

        Ui.section(this, root, "Undo");
        Ui.text(this, root,
                "Changing the Home app or disabling a launcher writes a settings backup first. "
                        + "Settings backup restores it; Restore also re-enables a disabled package.",
                Ui.MUTED, 12);
        Ui.button(this, Ui.row(this, root), "Settings backup…", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(SystemActivity.this, BackupActivity.class));
            }
        });

        Ui.section(this, root, "Boot logo");
        Ui.text(this, root,
                "The boot logo is a raw partition the bootloader draws before Android exists. "
                        + "Changing it needs root and a device that exposes a logo/splash partition; "
                        + "the backup and restore live on the next screen.",
                Ui.MUTED, 12);
        Ui.button(this, Ui.row(this, root), "Boot logo tool…", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(SystemActivity.this, BootLogoActivity.class));
            }
        });

        log = Ui.log(this, root);
        log.setText("");

        buildHomeList();
        showCurrent();
        loadShell();
    }

    @Override
    protected void onResume() {
        super.onResume();
        showCurrent();
    }

    private void showCurrent() {
        current.setText("Current Home: " + SystemHome.current(this));
        stock = SystemHome.stock(this);
        if (stock == null) {
            current.append("\nNo other Home app found.");
        } else {
            current.append("\nFirmware launcher: " + stock.label + "  (" + stock.packageName + ")");
        }
    }

    private void buildHomeList() {
        homeList.removeAllViews();
        List<SystemHome.App> homes = SystemHome.homes(this);
        for (final SystemHome.App app : homes) {
            LinearLayout row = Ui.row(this, homeList);
            TextView label = Ui.text(this, row, app.label + (app.self ? "  ·  this app" : ""),
                    Ui.TEXT, 13);
            label.setPadding(0, Ui.dp(this, 12), Ui.dp(this, 16), 0);
            if (app.self) {
                TextView note = Ui.text(this, row, app.packageName, Ui.MUTED, 11);
                note.setPadding(0, Ui.dp(this, 15), 0, 0);
                continue;
            }
            Ui.button(this, row, "Use as Home", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    confirmSetHome(app);
                }
            });
        }
    }

    private void confirmSetHome(final SystemHome.App app) {
        new AlertDialog.Builder(this)
                .setTitle("Make " + app.label + " the Home app?")
                .setMessage("Runs `cmd package set-home-activity " + app.component
                        + "`. The Home key and the start of the system will open this app.\n\n"
                        + "Your current settings are backed up first; Settings backup can undo this.")
                .setPositiveButton("Set as Home", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        Backup.safety(store, "home app change");
                        run("Asking the package manager…", new Task() {
                            @Override
                            public String run() {
                                return SystemHome.setHome(shell, app.component);
                            }
                        });
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void buildStockBox() {
        stockBox.removeAllViews();
        final SystemHome.App launcher = SystemHome.stock(this);
        if (launcher == null) {
            Ui.text(this, stockBox, "No stock launcher was found to disable.", Ui.MUTED, 12);
            return;
        }
        Ui.text(this, stockBox, launcher.label + "  ·  " + launcher.packageName, Ui.TEXT, 13);
        Ui.text(this, stockBox,
                "Disabling it stops the firmware launcher from drawing at boot, which is what makes "
                        + "a replacement Home look like the system launcher rather than a window on "
                        + "top of it. Re-enable it here at any time; Restore also does it. On Fire OS 5 "
                        + "the shell is refused (SecurityException, uid=2000) and nothing is changed.",
                Ui.MUTED, 12);
        LinearLayout row = Ui.row(this, stockBox);
        Ui.button(this, row, "Disable " + launcher.label, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmDisable(launcher);
            }
        });
        Ui.button(this, row, "Re-enable", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                run("Re-enabling " + launcher.packageName + "…", new Task() {
                    @Override
                    public String run() {
                        return SystemHome.enable(shell, launcher.packageName);
                    }
                });
            }
        });
    }

    private void confirmDisable(final SystemHome.App launcher) {
        new AlertDialog.Builder(this)
                .setTitle("Disable " + launcher.label + "?")
                .setMessage("`pm disable-user --user 0 " + launcher.packageName + "`\n\n"
                        + "Only do this after DeBloatTV is the Home app, or the Home key will have "
                        + "nothing to open. The package is not uninstalled and Restore re-enables it.\n\n"
                        + "A settings backup is written before the command runs.")
                .setPositiveButton("Disable", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        Backup.safety(store, "stock launcher disable");
                        run("Disabling " + launcher.packageName + "…", new Task() {
                            @Override
                            public String run() {
                                String result = SystemHome.disable(shell, launcher.packageName);
                                if (result.contains("Disabled: present")) {
                                    store.markApplied(launcher.packageName);
                                    android.util.Log.i("DebloatTV",
                                            "syshome: disabled stock launcher "
                                                    + launcher.packageName);
                                }
                                return result;
                            }
                        });
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void openHomePicker() {
        try {
            startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
            return;
        } catch (Throwable problem) {
            append("This firmware has no Home app picker: " + problem);
        }
        try {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        } catch (Throwable problem) {
            append("No settings screen either: " + problem);
        }
    }

    /** Opens the firmware launcher itself, so its own settings stay one press away. */
    private void openStock() {
        SystemHome.App launcher = SystemHome.stock(this);
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_HOME);
        if (launcher != null) {
            intent.setClassName(launcher.packageName, launcher.component.substring(
                    launcher.component.indexOf('/') + 1));
        }
        try {
            startActivity(intent);
        } catch (Throwable problem) {
            Toast.makeText(this, "Cannot open the system launcher", Toast.LENGTH_SHORT).show();
            append("open launcher: " + problem);
        }
    }

    private void loadShell() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final Shell opened = Shell.open(SystemActivity.this, new Adb.Log() {
                    @Override
                    public void line(String text) {
                        android.util.Log.i("DebloatTV", "syshome: " + text);
                    }
                }, 5555);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        shell = opened;
                        status.setText(opened.root ? "Shell: root"
                                : opened.adb ? "Shell: adb (uid 2000; package control may be refused)"
                                : "Shell: none — " + opened.error);
                        buildStockBox();
                    }
                });
            }
        }, "syshome-shell").start();
    }

    private interface Task {
        String run();
    }

    private void run(String message, final Task task) {
        append(message);
        if (shell == null) {
            append("Still opening the shell; try again in a moment.");
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String result = task.run();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        append(result);
                        showCurrent();
                    }
                });
            }
        }, "syshome-task").start();
    }

    private void append(String text) {
        if (log == null) {
            return;
        }
        String existing = log.getText().toString();
        log.setText(existing.length() == 0 ? text : existing + "\n\n" + text);
        android.util.Log.i("DebloatTV", "syshome: " + text.replace('\n', ' '));
    }
}
