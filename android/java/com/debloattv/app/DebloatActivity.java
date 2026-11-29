package com.debloattv.app;

import android.app.Activity;
import android.content.Intent;
import android.net.VpnService;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Two real debloat paths:
 *
 * 1. Telemetry blocking - a local DNS sinkhole (TelemetryVpn) that works on every firmware,
 *    including Fire OS 5, because it needs no root and no package-state permission.
 * 2. Package control - pm disable-user / pm disable through a shell that is only available with
 *    root or a working self-ADB connection. Every command is executed for real and verified with
 *    pm list packages -d; nothing is reported as done unless the device confirms it.
 */
public class DebloatActivity extends Activity {

    private final List<CheckBox> boxes = new ArrayList<CheckBox>();
    private final List<CheckBox> domainBoxes = new ArrayList<CheckBox>();
    private TextView log;
    private TextView vpnStatus;
    private Button runButton;
    private Button vpnButton;
    private Store store;
    private final android.os.Handler handler = new android.os.Handler();

    private final Runnable vpnTick = new Runnable() {
        @Override
        public void run() {
            updateVpnStatus();
            handler.postDelayed(this, 2000);
        }
    };

    /** Ticking several trackers in a row should reload the tunnel once, not once per tick. */
    private final Runnable reloadVpn = new Runnable() {
        @Override
        public void run() {
            if (TelemetryVpn.isRunning()) {
                TelemetryVpn.reload(DebloatActivity.this);
            }
            updateVpnStatus();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);

        LinearLayout root = Ui.screen(this, "Debloat & telemetry",
                "Telemetry blocking runs here and now. Package disabling runs wherever the firmware allows it.");

        final boolean packageControlBlocked = Capabilities.packageControlUnavailable();
        if (packageControlBlocked) {
            TextView warning = Ui.text(this, root, Capabilities.packageControlMessage(),
                    0xFFFFC46B, 12);
            warning.setBackgroundResource(R.drawable.row_bg);
            int pad = Ui.dp(this, 16);
            warning.setPadding(pad, pad, pad, pad);
        } else {
            Ui.text(this, root, Capabilities.platformLine(), Ui.MUTED, 12);
        }

        Ui.section(this, root, "Telemetry & ad blocking (works without root)");
        vpnStatus = Ui.text(this, root, "", Ui.MUTED, 12);
        CheckBox keepBlocking = Ui.check(this, root, "Keep blocking after a reboot",
                "Remembers your choice either way: on restarts the sinkhole after the TV boots, off "
                        + "leaves it off.", store.blockingDesired());
        keepBlocking.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton button, boolean checked) {
                store.setBlockingDesired(checked);
                android.util.Log.i("DebloatTV", "blocking: desired " + (checked ? "on" : "off"));
                if (!checked && TelemetryVpn.isRunning()) {
                    TelemetryVpn.stop(DebloatActivity.this);
                }
                updateVpnStatus();
            }
        });
        CheckBox blockAds = Ui.check(this, root, "Block ads inside apps",
                "Ad networks that apps and games embed: AppLovin, Unity Ads, ironSource, Vungle, "
                        + "Chartboost, AdColony, Google and Amazon ads, Pangle, and the big ad exchanges. "
                        + "Turning it off keeps telemetry blocked but lets in-app ads through.",
                store.blockInAppAds());
        blockAds.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton button, boolean checked) {
                store.setBlockInAppAds(checked);
                android.util.Log.i("DebloatTV", "blocking: in-app ads " + (checked ? "on" : "off"));
                append("In-app ads: " + (checked ? "blocked" : "allowed")
                        + " · " + Blocklist.activeCount(checked, store.allowedDomains())
                        + " domains active.");
                if (store.blockingDesired() || TelemetryVpn.isRunning()) {
                    TelemetryVpn.reload(DebloatActivity.this);
                }
                updateVpnStatus();
            }
        });

        LinearLayout vpnRow = Ui.row(this, root);
        vpnButton = Ui.button(this, vpnRow, "Start blocking", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleBlocking();
            }
        });
        Ui.text(this, root,
                "Runs a local DNS sinkhole for " + Blocklist.telemetryCount() + " telemetry domains"
                        + " and " + Blocklist.adsCount() + " ad-network domains, for every app on this device."
                        + " Normal traffic is forwarded untouched. Only one VPN can run at a time, so turn"
                        + " off any other VPN first.",
                Ui.MUTED, 12);

        Ui.section(this, root, "Trackers to block (one row per server)");
        Ui.text(this, root,
                "These ticks work on every firmware, including this one: ticked means the sinkhole "
                        + "answers that server with NXDOMAIN. Everything is ticked by default; untick a "
                        + "row only if a service you need stops working. The package list further down is "
                        + "a different thing and only runs where the firmware allows it.",
                Ui.MUTED, 12);
        buildDomains(root);

        log = Ui.log(this, root);

        buildSection(root, "Telemetry & advertising", Catalog.telemetry(), packageControlBlocked);
        buildSection(root, "Ads and home-screen content", Catalog.adsAndRecommendations(),
                packageControlBlocked);
        buildSection(root, "Optional (off by default)", Catalog.optional(), packageControlBlocked);

        if (packageControlBlocked) {
            Ui.text(this, root,
                    "The package ticks above stay greyed out because this firmware refuses package "
                            + "changes. The tracker ticks near the top of this screen are the ones that "
                            + "actually stop data leaving the box here, and they need no shell.",
                    Ui.MUTED, 12);
        }

        LinearLayout row = Ui.row(this, root);
        runButton = Ui.button(this, row, "Run selected", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                run();
            }
        });
        if (packageControlBlocked) {
            runButton.setEnabled(false);
            runButton.setText("Package control unavailable here");
            runButton.setAlpha(0.5f);
        }
        Ui.button(this, row, "Re-enable all from this app", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(DebloatActivity.this, RestoreActivity.class));
            }
        });

        append("Ready. " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                + ", Android " + android.os.Build.VERSION.RELEASE
                + " (SDK " + android.os.Build.VERSION.SDK_INT + ").");
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateVpnStatus();
        handler.postDelayed(vpnTick, 2000);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacksAndMessages(null);
        super.onPause();
    }

    private void toggleBlocking() {
        if (TelemetryVpn.isRunning()) {
            TelemetryVpn.stop(this);
            store.setBlockingDesired(false);
            android.util.Log.i("DebloatTV", "blocking: desired off (user stopped it)");
            append("Telemetry blocking: stopping. It will stay off after a restart.");
            updateVpnStatus();
            return;
        }
        Intent prepare = VpnService.prepare(this);
        if (prepare != null) {
            startActivityForResult(prepare, 7);
        } else {
            startBlocking();
        }
    }

    private void startBlocking() {
        TelemetryVpn.start(this);
        store.setBlockingDesired(true);
        android.util.Log.i("DebloatTV", "blocking: desired on (user started it)");
        append("Telemetry blocking: starting the local DNS sinkhole. It will come back after a restart.");
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                updateVpnStatus();
            }
        }, 1500);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 7) {
            if (resultCode == RESULT_OK) {
                startBlocking();
            } else {
                append("Telemetry blocking: the system did not grant the VPN permission.");
            }
        }
    }

    private void updateVpnStatus() {
        if (TelemetryVpn.isActive(this)) {
            String last = TelemetryVpn.lastBlocked == null || TelemetryVpn.lastBlocked.length() == 0
                    ? "—" : TelemetryVpn.lastBlocked;
            vpnStatus.setText("Active · " + TelemetryVpn.blocked.get() + " lookups blocked against "
                    + Blocklist.activeCount(store.blockInAppAds(), store.allowedDomains())
                    + " domains (in-app ads "
                    + (store.blockInAppAds() ? "on" : "off") + "), "
                    + TelemetryVpn.forwarded.get() + " forwarded · last: " + last);
            vpnButton.setText("Stop blocking");
        } else {
            if (TelemetryVpn.lastError != null) {
                vpnStatus.setText("Not running: " + TelemetryVpn.lastError
                        + (store.blockingDesired()
                        ? " · Android allows one VPN at a time, so turn the other one off; "
                        + "blocking retries by itself."
                        : ""));
            } else if (store.blockingDesired()) {
                vpnStatus.setText("Set to run, waiting for the VPN slot (another VPN app may hold it).");
            } else {
                vpnStatus.setText("Off · " + Blocklist.activeCount(store.blockInAppAds(),
                        store.allowedDomains())
                    + " telemetry/ad domains are not being blocked right now.");
            }
            vpnButton.setText("Start blocking");
        }
    }

    /**
     * One tick per telemetry server. This is the blocking control that works on Fire OS 5, where
     * package control is refused: unticked means "allowed" and is stored in the allow-list the
     * sinkhole reads when the tunnel opens.
     */
    private void buildDomains(LinearLayout root) {
        List<String> domains = new ArrayList<String>(Blocklist.telemetry());
        java.util.Collections.sort(domains);
        domainBoxes.clear();
        for (final String domain : domains) {
            CheckBox box = Ui.check(this, root, domain, null, !store.isDomainAllowed(domain));
            box.setTag(domain);
            box.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(android.widget.CompoundButton button, boolean checked) {
                    if (updatingDomains) {
                        return;
                    }
                    store.setDomainAllowed(domain, !checked);
                    append((checked ? "block " : "allow") + ": " + domain);
                    android.util.Log.i("DebloatTV", "blocking: " + (checked ? "block " : "allow ")
                            + domain + " (" + (Blocklist.telemetryCount()
                            - store.allowedDomains().size()) + " telemetry domains ticked)");
                    handler.removeCallbacks(reloadVpn);
                    handler.postDelayed(reloadVpn, 600);
                }
            });
            domainBoxes.add(box);
        }

        LinearLayout row = Ui.row(this, root);
        Ui.button(this, row, "Block all trackers", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                store.clearAllowedDomains();
                updatingDomains = true;
                for (CheckBox box : domainBoxes) {
                    box.setChecked(true);
                }
                updatingDomains = false;
                append("All " + Blocklist.telemetryCount() + " telemetry domains are blocked again.");
                handler.removeCallbacks(reloadVpn);
                handler.postDelayed(reloadVpn, 200);
            }
        });
    }

    private boolean updatingDomains;

    private void buildSection(LinearLayout root, String title, List<Catalog.Item> items,
                              boolean packageControlBlocked) {
        Ui.section(this, root, title);
        for (Catalog.Item item : items) {
            if (Catalog.isProtected(item.pkg)) {
                continue;
            }
            String detail = item.risk == null ? item.pkg : item.pkg + " — " + item.risk;
            boolean ticked = store.packageSelected(item.pkg, item.defaultOn);
            CheckBox box = Ui.check(this, root, item.label, detail, ticked);
            box.setTag(item.pkg);
            box.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(android.widget.CompoundButton button, boolean checked) {
                    String pkg = (String) button.getTag();
                    if (pkg != null) {
                        store.setPackageSelected(pkg, checked);
                    }
                }
            });
            if (packageControlBlocked) {
                // The firmware refuses these by design: show what they are, but do not offer the
                // action and do not leave a tick that implies it can be applied.
                box.setEnabled(false);
                box.setAlpha(0.45f);
                box.setChecked(false);
            }
            boxes.add(box);
        }
    }

    private void append(final String text) {
        android.util.Log.i("DebloatTV", "debloat: " + text);
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                log.setText(log.getText() + "\n" + text);
            }
        });
    }

    private void run() {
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
            append("Nothing selected.");
            return;
        }
        runButton.setEnabled(false);
        append("\n— run started —");

        new Thread(new Runnable() {
            @Override
            public void run() {
                Shell shell = Access.get(DebloatActivity.this, new Adb.Log() {
                    @Override
                    public void line(String text) {
                        append(text);
                    }
                }, true);
                if (!shell.available()) {
                    append(shell.error == null ? "No privileged access." : shell.error);
                    append("Package control needs root or a working self-ADB connection. Telemetry "
                            + "blocking above works on this firmware without either.");
                    enableRun();
                    return;
                }

                Set<String> disabled = disabledPackages(shell);
                int attempted = 0;
                int refused = 0;
                List<String> applied = new ArrayList<String>();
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
                    attempted++;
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
                for (String pkg : selected) {
                    if (Catalog.isProtected(pkg)) {
                        continue;
                    }
                    if (after.contains(pkg)) {
                        applied.add(pkg);
                        store.markApplied(pkg);
                    }
                }

                if (attempted > 0 && refused == attempted) {
                    append("");
                    append("This firmware refused every package. Fire OS 5 denies package-state changes to "
                            + "uid 2000 even when it comes from adb, so package control cannot run here.");
                    if (firmwareError != null) {
                        append("Device said: " + firmwareError);
                    }
                    append("The DNS blocker above is the telemetry path that works on this firmware.");
                }

                String summary = "selected=" + selected.size()
                        + " already-disabled=" + (selected.size() - attempted)
                        + " attempted=" + attempted
                        + " confirmed-disabled=" + applied.size()
                        + " refused=" + refused;
                append(summary);

                String report = store.writeReport("debloat",
                        summary + "\n\nconfirmed:\n" + join(applied) + "\n\nall disabled on device:\n"
                                + join(new ArrayList<String>(after)));
                append("report: " + report);
                enableRun();
            }
        }).start();
    }

    private void enableRun() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                runButton.setEnabled(true);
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
        if (values.isEmpty()) {
            return "(none)";
        }
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            builder.append(value).append('\n');
        }
        return builder.toString().trim();
    }
}
