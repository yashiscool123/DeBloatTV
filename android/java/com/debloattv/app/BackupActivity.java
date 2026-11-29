package com.debloattv.app;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.List;

/**
 * Settings backups: take one, look at what exists, put one back.
 *
 * <p>This is the undo path for every setting change. The app also takes a safety copy by itself
 * before an action that rewrites a lot at once, so a user who never opened this screen still has a
 * way back.</p>
 */
public class BackupActivity extends Activity {

    private Store store;
    private LinearLayout list;
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);

        LinearLayout root = Ui.screen(this, "Settings backup",
                "Undo any setting change by putting a snapshot back.");
        Ui.text(this, root,
                "A backup stores every setting this app owns: theme colours, wallpaper choice, "
                        + "opacity and background layer, glass finish, widget choices, saved theme "
                        + "profiles, the blocking flag and the list of disabled packages. It does not "
                        + "contain pictures or the apps themselves.",
                Ui.MUTED, 12);
        Ui.text(this, root,
                "Safety copies are written automatically before disabling a launcher, writing a boot "
                        + "logo, applying a theme profile or resetting the home screen.",
                Ui.MUTED, 11);

        Ui.button(this, Ui.row(this, root), "Back up now", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                File file = Backup.save(store, "manual");
                say(file == null ? "Backup failed: shared storage refused the write."
                        : "Backup written: " + file.getName());
                refresh();
            }
        });

        status = Ui.text(this, root, "", Ui.MUTED, 12);
        Ui.section(this, root, "Backups");
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);
        refresh();
    }

    private void refresh() {
        if (list == null) {
            return;
        }
        list.removeAllViews();
        List<File> files = Backup.list();
        status.setText(files.size() + " backup(s) in " + Backup.folder().getAbsolutePath());
        if (files.isEmpty()) {
            Ui.text(this, list, "No backup yet. Press Back up now.", Ui.MUTED, 12);
            return;
        }
        int shown = 0;
        for (final File file : files) {
            if (shown >= 20) {
                break;
            }
            shown++;
            LinearLayout row = Ui.row(this, list);
            TextView name = Ui.text(this, row, Backup.describe(file), Ui.TEXT, 13);
            name.setPadding(0, Ui.dp(this, 14), Ui.dp(this, 16), 0);
            Ui.button(this, row, "Restore", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    confirmRestore(file);
                }
            });
            Ui.button(this, row, "Delete", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    confirmDelete(file);
                }
            });
        }
    }

    private void confirmRestore(final File file) {
        Ui.caution(this, "Restore settings from " + file.getName() + "?",
                "This replaces every saved setting with the snapshot taken "
                        + Backup.describe(file) + " — theme, wallpaper and opacity, glass finish, "
                        + "widgets, saved profiles, the blocking flag and the disabled-package list.\n\n"
                        + "The current state is backed up first, so this is itself undoable. The "
                        + "clean home and the theme screen show the restored values the next time they "
                        + "open.",
                "Restore", new Runnable() {
                    @Override
                    public void run() {
                        File saved = Backup.safety(store, "restoring " + file.getName());
                        int count = Backup.restore(store, file);
                        android.util.Log.i("DebloatTV", "backup: user restored " + file.getName()
                                + " (" + count + " settings); safety copy "
                                + (saved == null ? "FAILED" : saved.getName()));
                        say("Restored " + count + " settings from " + file.getName());
                        refresh();
                    }
                });
    }

    private void confirmDelete(final File file) {
        Ui.caution(this, "Delete this backup?",
                file.getName() + " will be removed. Other backups are not touched.",
                "Delete", new Runnable() {
                    @Override
                    public void run() {
                        say(Backup.delete(file) ? "Deleted " + file.getName()
                                : "Could not delete " + file.getName());
                        refresh();
                    }
                });
    }

    private void say(String text) {
        if (status != null) {
            status.setText(text);
        }
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }
}
