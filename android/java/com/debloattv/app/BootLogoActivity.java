package com.debloattv.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Boot logo tool: backup, choose an image, write, restore.
 *
 * <p>Every read and write goes to the logo partition through root, so the screen starts by opening a
 * shell and saying plainly whether it has one. Without root (every retail Fire TV, and every Android
 * TV / Google TV with a locked bootloader) the controls stay disabled with the reason, instead of
 * offering a button that cannot work.</p>
 */
public class BootLogoActivity extends Activity {

    private Store store;
    private Shell shell;
    private TextView status;
    private TextView log;
    private LinearLayout imageRow;
    private LinearLayout actionRow;
    private final List<BootLogo.Partition> partitions = new ArrayList<BootLogo.Partition>();
    private BootLogo.Partition partition;
    private File chosen;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);

        LinearLayout root = Ui.screen(this, "Boot logo",
                "Replace the picture the bootloader draws before Android starts.");

        status = Ui.text(this, root, "Opening a shell…", Ui.MUTED, 13);
        Ui.text(this, root,
                "Android has no API for the boot logo: it lives in a raw flash partition that the "
                        + "bootloader reads before the system exists. Changing it needs root, and this "
                        + "tool only ever writes a partition whose name says logo or splash — never "
                        + "boot, bootloader or recovery. A full backup is taken first and can be "
                        + "restored from here.",
                Ui.MUTED, 12);

        Ui.section(this, root, "What this device allows");
        partition = null;
        imageRow = new LinearLayout(this);
        imageRow.setOrientation(LinearLayout.VERTICAL);
        root.addView(imageRow);

        Ui.section(this, root, "Image");
        Ui.text(this, root,
                "Only an uncompressed 24-bit BMP is accepted, which is what U-Boot and MTK splash "
                        + "readers understand. A picture the bootloader cannot parse shows no logo "
                        + "until you restore the backup; it does not change the system itself.",
                Ui.MUTED, 12);
        LinearLayout pickRow = Ui.row(this, root);
        Ui.button(this, pickRow, "Choose a BMP…", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseImage();
            }
        });
        actionRow = Ui.row(this, root);

        log = Ui.log(this, root);
        log.setText("");

        load();
    }

    /** Detects root, the logo partitions and the images in one background pass. */
    private void load() {
        final TextView localStatus = status;
        localStatus.setText("Checking root and looking for a logo partition…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final Shell opened = Shell.open(BootLogoActivity.this, new Adb.Log() {
                    @Override
                    public void line(String text) {
                        android.util.Log.i("DebloatTV", "bootlogo: " + text);
                    }
                }, 5555);
                final List<BootLogo.Partition> found = BootLogo.partitions(opened);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        shell = opened;
                        partitions.clear();
                        partitions.addAll(found);
                        showPartitions();
                        showActions();
                    }
                });
            }
        }, "bootlogo-detect").start();
    }

    private void showPartitions() {
        imageRow.removeAllViews();
        if (!shell.available() || !shell.root) {
            String reason = shell.root ? "" : (shell.available()
                    ? "Shell access is the adb user, which cannot read a flash partition.\n"
                    : "No root or adb shell access.\n" + shell.error);
            Ui.text(this, imageRow,
                    "Boot logo changing is not possible on this device from an app.\n\n" + reason
                            + "\nFire TV, Android TV and Google TV retail boxes ship with a locked "
                            + "bootloader; the logo is part of the boot chain and the only official "
                            + "way to change it is a vendor firmware update. On a rooted box (Magisk, "
                            + "unlocked bootloader) the controls below become available.",
                    Ui.MUTED, 12);
            status.setText(shell.root ? "Root available, no logo partition found"
                    : "No root: this firmware cannot change its boot logo from an app");
            return;
        }
        if (partitions.isEmpty()) {
            Ui.text(this, imageRow,
                    "Root is available, but no partition named logo/splash was found under "
                            + "/dev/block/by-name. This box may keep the logo inside the boot image "
                            + "or the bootloader itself; the app will not guess a partition.",
                    Ui.MUTED, 12);
            status.setText("Root available · no logo partition found");
            return;
        }
        String remembered = store.bootLogoPartition();
        for (BootLogo.Partition candidate : partitions) {
            if (candidate.path.equals(remembered)) {
                partition = candidate;
            }
        }
        if (partition == null) {
            partition = partitions.get(0);
        }
        final LinearLayout choices = Ui.row(this, imageRow);
        for (final BootLogo.Partition candidate : partitions) {
            TextView chip = Ui.chip(this, choices,
                    candidate.name + (candidate == partition ? "  ✓" : ""),
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            partition = candidate;
                            store.setBootLogoPartition(candidate.path);
                            showPartitions();
                            showActions();
                        }
                    });
            chip.setContentDescription("Logo partition " + candidate.name);
        }
        File backup = BootLogo.backupFile(partition);
        status.setText("Root available · partition " + partition.path
                + (backup.exists() ? " · backup " + Ui.bytes(backup.length()) : " · no backup yet"));
    }

    private void showActions() {
        actionRow.removeAllViews();
        if (shell == null || !shell.root || partition == null) {
            return;
        }
        final File backup = BootLogo.backupFile(partition);
        Ui.button(this, actionRow, "Back up current logo", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                run("Backing up " + partition.path + "…", new Task() {
                    @Override
                    public String run() {
                        return BootLogo.backup(shell, partition);
                    }
                });
            }
        });
        Ui.button(this, actionRow, "Write chosen image", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (chosen == null) {
                    Toast.makeText(BootLogoActivity.this, "Choose a BMP first",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                String problem = BootLogo.bmpProblem(chosen);
                if (problem != null) {
                    append(problem);
                    return;
                }
                if (!backup.exists() || backup.length() <= 0) {
                    append("Take a backup of " + partition.path + " before writing.");
                    return;
                }
                confirmWrite(chosen);
            }
        });
        Ui.button(this, actionRow, "Restore backup", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!backup.exists()) {
                    append("There is no backup to restore.");
                    return;
                }
                confirmRestore(backup);
            }
        });
    }

    /** A typed confirmation, so a remote's OK button cannot flash a partition by accident. */
    private void confirmWrite(final File image) {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("type WRITE");
        new AlertDialog.Builder(this)
                .setTitle("Write " + partition.name + "?")
                .setMessage("This overwrites " + partition.path + " with " + image.getName()
                        + " (" + BootLogo.describe(image) + ").\n\nA full partition backup exists at "
                        + BootLogo.backupFile(partition).getName()
                        + ", and your app settings are snapshotted first. If the logo disappears or "
                        + "the TV stops booting, restore it from this screen with `adb` or a root "
                        + "shell.\n\nType WRITE to continue.")
                .setView(input)
                .setPositiveButton("Write", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (!"WRITE".equals(input.getText().toString().trim())) {
                            append("Nothing written: the confirmation did not match.");
                            return;
                        }
                        Backup.safety(store, "boot logo write");
                        run("Writing " + partition.path + "…", new Task() {
                            @Override
                            public String run() {
                                return BootLogo.flash(shell, partition, image);
                            }
                        });
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmRestore(final File backup) {
        new AlertDialog.Builder(this)
                .setTitle("Restore the original logo?")
                .setMessage("This writes " + backup.getName() + " (" + Ui.bytes(backup.length())
                        + ") back to " + partition.path + ".")
                .setPositiveButton("Restore", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        run("Restoring " + partition.path + "…", new Task() {
                            @Override
                            public String run() {
                                return BootLogo.restore(shell, partition, backup);
                            }
                        });
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void chooseImage() {
        final List<File> files = BootLogo.images(this);
        if (files.isEmpty()) {
            append("No BMP found. Put a 24-bit .bmp in /sdcard/Pictures or /sdcard/Download, then "
                    + "reopen this screen.");
            return;
        }
        String[] names = new String[files.size()];
        for (int i = 0; i < files.size(); i++) {
            names[i] = files.get(i).getName();
        }
        new AlertDialog.Builder(this)
                .setTitle("Choose a BMP")
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        File source = files.get(which);
                        String problem = BootLogo.bmpProblem(source);
                        if (problem != null) {
                            append(problem);
                            chosen = null;
                            return;
                        }
                        chosen = BootLogo.keep(BootLogoActivity.this, source);
                        append("Image: " + source.getName() + " · " + BootLogo.describe(chosen));
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private interface Task {
        String run();
    }

    private void run(String message, final Task task) {
        append(message);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String result = task.run();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        append(result);
                        showPartitions();
                        showActions();
                    }
                });
            }
        }, "bootlogo-write").start();
    }

    private void append(String text) {
        if (log == null) {
            return;
        }
        String current = log.getText().toString();
        log.setText(current.length() == 0 ? text : current + "\n\n" + text);
    }
}
