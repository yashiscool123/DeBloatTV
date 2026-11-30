package com.debloattv.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Landing screen: what the box is, whether the app has shell rights, and the modules. */
public class MainActivity extends Activity {

    private TextView status;
    private TextView device;
    private TextView diagnostics;
    private TextView blocking;
    private TextView weatherLine;
    private TextView unlock;
    private LinearLayout checkList;
    private Store store;
    private final android.os.Handler handler = new android.os.Handler();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);

        LinearLayout root = Ui.screen(this, getString(R.string.app_name),
                getString(R.string.subtitle));

        device = Ui.text(this, root, "", Ui.MUTED, 13);
        Ui.text(this, root, Capabilities.platformLine(), Ui.MUTED, 12);
        status = Ui.text(this, root, "", Ui.TEXT, 14);
        blocking = Ui.text(this, root, "", Ui.MUTED, 13);
        diagnostics = Ui.log(this, root);
        diagnostics.setVisibility(View.GONE);

        Ui.section(this, root, "Before you start");
        Ui.text(this, root,
                "Checked on every launch. Anything marked with a cross says what to fix; the rest "
                        + "of the app still works.",
                Ui.MUTED, 12);
        checkList = new LinearLayout(this);
        checkList.setOrientation(LinearLayout.VERTICAL);
        root.addView(checkList);
        Ui.button(this, Ui.row(this, root), "Re-check", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refresh();
            }
        });

        // Home first: it is what the app is for on a TV that will not give up its launcher.
        Ui.section(this, root, "Home screen");
        Ui.text(this, root,
                "A clean home screen with your wallpaper, your name, a clock and the weather for "
                        + "your IP location. " + Capabilities.homeMessage(),
                Ui.MUTED, 12);

        CheckBox bootHome = Ui.check(this, root, "Open DeBloatTV after every restart",
                "On by default. Turn this off to leave the TV on Amazon's launcher after a restart; "
                        + "the Home key still returns to Amazon's launcher either way.",
                store.startHomeOnBoot());
        bootHome.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton button, boolean checked) {
                store.setStartHomeOnBoot(checked);
                android.util.Log.i("DebloatTV", "boot home: " + (checked ? "on" : "off"));
            }
        });

        LinearLayout homeRow = Ui.row(this, root);
        Ui.button(this, homeRow, "Open clean home", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, HomeActivity.class));
            }
        });
        Ui.button(this, homeRow, "Theme & weather", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, ThemeActivity.class));
            }
        });
        Ui.button(this, homeRow, "Diagnostics", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, DiagnosticsActivity.class));
            }
        });

        // Home replacement and the boot logo are firmware-level changes; they get their own screen
        // rather than a checkbox here.
        LinearLayout systemRow = Ui.row(this, root);
        Ui.button(this, systemRow, "System home & boot", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SystemActivity.class));
            }
        });
        Ui.button(this, systemRow, "Boot logo", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, BootLogoActivity.class));
            }
        });

        weatherLine = Ui.text(this, root, "", Ui.MUTED, 12);

        Ui.section(this, root, "Access");
        Ui.text(this, root,
                "Debloat needs shell rights. The app can use root, or its own ADB connection to this "
                        + "device on 127.0.0.1:5555. Turn on ADB debugging, then press Reconnect and accept "
                        + "the prompt on the TV.",
                Ui.MUTED, 12);

        LinearLayout accessRow = Ui.row(this, root);
        Ui.button(this, accessRow, "Reconnect", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Access.shell = null;
                refresh();
            }
        });
        Ui.button(this, accessRow, "Show log", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                diagnostics.setVisibility(
                        diagnostics.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            }
        });

        Ui.section(this, root, "Bootloader & root (read-only)");
        unlock = Ui.text(this, root, "Reading boot state…", Ui.MUTED, 12);
        Ui.text(this, root,
                "What this firmware reports about verified boot, the flash lock, OEM unlocking and "
                        + "su. Nothing here writes, unlocks, flashes or reboots.",
                Ui.MUTED, 11);

        Ui.text(this, root,
                "Not sure what to remove? Bloat & memory lists the packages TV boxes and Fire TV "
                        + "sticks usually carry, filtered to what this device actually has, and what "
                        + "is using RAM right now.",
                Ui.MUTED, 12);

        Ui.section(this, root, "Modules");
        LinearLayout row1 = Ui.row(this, root);
        Ui.button(this, row1, "Debloat & telemetry", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, DebloatActivity.class));
            }
        });
        Ui.button(this, row1, "Bloat & memory", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SuggestionsActivity.class));
            }
        });
        Ui.button(this, row1, "Speedup & storage", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SpeedupActivity.class));
            }
        });
        Ui.button(this, row1, "Restore", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, RestoreActivity.class));
            }
        });

        Ui.section(this, root, "Notes");
        Ui.text(this, root,
                "Every action is re-runnable: packages already disabled are skipped, already-deleted "
                        + "files are ignored, and Restore re-enables whatever this app disabled. "
                        + "Nothing is ever uninstalled.",
                Ui.MUTED, 12);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onPause() {
        handler.removeCallbacksAndMessages(null);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /** Shows every prerequisite with a tick or a cross and, when it fails, what to do. */
    private void renderChecks(java.util.List<Prerequisites.Check> checks) {
        checkList.removeAllViews();
        for (Prerequisites.Check check : checks) {
            TextView line = new TextView(this);
            line.setText((check.ok ? "\u2714  " : "\u2716  ") + check.label + " — " + check.detail);
            line.setTextSize(12);
            line.setTextColor(check.ok ? 0xFF35D07F : 0xFFFFC46B);
            line.setPadding(0, Ui.dp(this, 3), 0, Ui.dp(this, 3));
            checkList.addView(line);
        }
    }

    private void refresh() {
        device.setText(android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                + "  ·  Android " + android.os.Build.VERSION.RELEASE
                + " (SDK " + android.os.Build.VERSION.SDK_INT + ")");
        weatherLine.setText("Weather refreshes every " + store.weatherIntervalMinutes()
                + " minutes on the clean home. Change the interval in Theme & weather.");
        status.setText("Checking access…");
        diagnostics.setText("");
        blocking.setText((TelemetryVpn.isActive(this)
                ? "Telemetry & ad blocking: active · " + TelemetryVpn.blocked.get() + " lookups blocked"
                : store.blockingDesired()
                ? "Telemetry & ad blocking: off right now, but set to start again after a reboot"
                : "Telemetry & ad blocking: off (start it in Debloat & telemetry)")
                + " · in-app ads " + (store.blockInAppAds() ? "on" : "off"));

        new Thread(new Runnable() {
            @Override
            public void run() {
                final StringBuilder log = new StringBuilder();
                final Shell shell = Access.get(MainActivity.this, new Adb.Log() {
                    @Override
                    public void line(final String text) {
                        android.util.Log.i("DebloatTV", text);
                        log.append(text).append('\n');
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                diagnostics.setText(diagnostics.getText() + "\n" + text);
                            }
                        });
                    }
                }, false);

                // Read in-process first: on the AFTT the app has neither root nor a usable adb
                // shell, so a shell-only readout would be blank on the device that needs it most.
                String dump = BootFacts.propDump();
                if (dump == null && shell.available()) {
                    dump = shell.run("getprop");
                }
                final Unlock facts = Unlock.read(dump, BootFacts.suPath(), shell.root);

                final String message;
                if (shell.root) {
                    message = "Access: root. Package changes will work on this firmware.";
                } else if (shell.adb) {
                    message = "Access: adb shell. Package changes work where the firmware allows pm "
                            + "disable-user (Android TV / Google TV, Fire OS 6+). Fire OS 5 refuses it.";
                } else {
                    message = shell.error == null ? "Access: none." : shell.error;
                }

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        status.setText(message);
                        if (!shell.available()) {
                            status.setText(message + "\nIf ADB stops answering entirely, reboot the TV: "
                                    + "Fire OS 5's adbd can wedge after a refused connection.");
                        }
                        renderChecks(Prerequisites.all(MainActivity.this, shell));
                        StringBuilder unlockText = new StringBuilder();
                        for (String line : facts.lines()) {
                            if (unlockText.length() > 0) unlockText.append('\n');
                            unlockText.append(line);
                        }
                        unlock.setText(unlockText.toString());
                    }
                });
            }
        }).start();
    }
}
