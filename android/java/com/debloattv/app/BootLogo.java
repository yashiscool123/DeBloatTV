package com.debloattv.app;

import android.content.Context;
import android.os.Environment;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Boot logo replacement, for devices where it is actually possible.
 *
 * <p>Android has no API for the boot logo. It lives in a raw flash partition that the bootloader
 * draws before Android exists, so changing it is a block-device write and needs root. This class
 * only ever touches a partition whose name says logo/splash/bootlogo, always takes a full backup
 * first, and refuses to write anything that is not a valid 24/32-bit uncompressed BMP — the format
 * every U-Boot/MTK splash reader in the wild understands.</p>
 *
 * <p>No root, no partition, or a locked bootloader (every retail Fire TV, Android TV and Google TV
 * box) means the screen reports that and does nothing. That is the true answer, not a limitation
 * of the UI.</p>
 */
public final class BootLogo {

    /** A flash partition that looks like the boot logo. */
    public static final class Partition {
        public final String name;
        public final String path;

        Partition(String name, String path) {
            this.name = name;
            this.path = path;
        }
    }

    private BootLogo() {
    }

    /**
     * Reads the by-name directories this device exposes. Only partitions whose name mentions a
     * logo are returned; {@code boot}, {@code bootloader} and {@code recovery} are never offered.
     */
    public static List<Partition> partitions(Shell shell) {
        List<Partition> found = new ArrayList<Partition>();
        if (shell == null || !shell.root) {
            return found;
        }
        String[] roots = {
                "/dev/block/by-name",
                "/dev/block/bootdevice/by-name",
                "/dev/block/platform/mstar_mci.0/by-name"
        };
        for (String root : roots) {
            collect(shell, root, found);
        }
        if (found.isEmpty()) {
            String globs = shell.run("ls -d /dev/block/platform/*/by-name 2>/dev/null");
            if (globs != null) {
                for (String line : globs.split("\n")) {
                    String path = line.trim();
                    if (path.startsWith("/dev/block/")) {
                        collect(shell, path, found);
                    }
                }
            }
        }
        return found;
    }

    private static void collect(Shell shell, String directory, List<Partition> into) {
        String listing = shell.run("ls " + directory + " 2>/dev/null");
        if (listing == null) {
            return;
        }
        for (String line : listing.split("\n")) {
            String name = line.trim();
            if (name.length() == 0 || name.contains("/")) {
                continue;
            }
            String lower = name.toLowerCase(Locale.US);
            boolean logo = lower.contains("logo") || lower.contains("splash");
            boolean safe = !lower.contains("bootloader") && !lower.startsWith("boot")
                    && !lower.contains("recovery") && !lower.contains("aboot");
            if (!logo || !safe) {
                continue;
            }
            String path = directory + "/" + name;
            boolean duplicate = false;
            for (Partition partition : into) {
                if (partition.path.equals(path)) {
                    duplicate = true;
                }
            }
            if (!duplicate) {
                into.add(new Partition(name, path));
            }
        }
    }

    /** Where the backup of that partition is kept, next to the reports. */
    public static File backupFile(Partition partition) {
        File folder = new File(Environment.getExternalStorageDirectory(), "DebloatTV");
        if (!folder.exists()) {
            folder.mkdirs();
        }
        return new File(folder, "bootlogo-" + partition.name + ".img");
    }

    /** Copies the whole partition to the backup file. The write is the only thing root is for. */
    public static String backup(Shell shell, Partition partition) {
        if (shell == null || !shell.root) {
            return "Root is required to read a flash partition. No root here.";
        }
        File target = backupFile(partition);
        if (target.exists() && !target.delete()) {
            return "Cannot replace the existing backup at " + target.getAbsolutePath();
        }
        String command = "dd if=" + partition.path + " of=" + target.getAbsolutePath();
        String raw = shell.run(command);
        long bytes = target.length();
        android.util.Log.i("DebloatTV", "bootlogo: backup " + partition.path + " -> "
                + target.getAbsolutePath() + " (" + bytes + " bytes)");
        if (bytes <= 0) {
            return "$ " + command + "\n" + raw + "\nNo backup written.";
        }
        shell.run("chmod 644 " + target.getAbsolutePath());
        return "$ " + command + "\n" + raw + "\nBackup: " + target.getAbsolutePath()
                + " (" + Ui.bytes(bytes) + ")";
    }

    /** Writes a backup image back to its partition. */
    public static String restore(Shell shell, Partition partition, File backup) {
        if (shell == null || !shell.root) {
            return "Root is required to write a flash partition. No root here.";
        }
        if (backup == null || !backup.exists() || backup.length() <= 0) {
            return "No backup file to restore. Take a backup before changing anything.";
        }
        String command = "dd if=" + backup.getAbsolutePath() + " of=" + partition.path;
        String raw = shell.run(command);
        shell.run("sync");
        android.util.Log.i("DebloatTV", "bootlogo: restored " + partition.path + " from "
                + backup.getAbsolutePath());
        return "$ " + command + "\n" + raw
                + "\nWritten. Reboot the TV to see the original logo again.";
    }

    /**
     * Writes a splash image over the logo partition. The caller checks the BMP and confirms first;
     * this method still refuses anything without a backup, so a mistyped path cannot be the only
     * safeguard.
     */
    public static String flash(Shell shell, Partition partition, File image) {
        if (shell == null || !shell.root) {
            return "Root is required to write a flash partition. No root here.";
        }
        if (image == null || !image.exists()) {
            return "Choose an image first.";
        }
        File backup = backupFile(partition);
        if (!backup.exists() || backup.length() <= 0) {
            return "Refusing to write without a backup of " + partition.path
                    + ". Take the backup first.";
        }
        String problem = bmpProblem(image);
        if (problem != null) {
            return problem;
        }
        String command = "dd if=" + image.getAbsolutePath() + " of=" + partition.path;
        String raw = shell.run(command);
        shell.run("sync");
        android.util.Log.i("DebloatTV", "bootlogo: flashed " + image.getAbsolutePath()
                + " (" + image.length() + " bytes) to " + partition.path);
        return "$ " + command + "\n" + raw
                + "\nWritten. Reboot to see it; restore " + backup.getName()
                + " if the logo is missing or the TV does not start.";
    }

    /** Null when the file is a BMP this tool is willing to write, otherwise the reason. */
    public static String bmpProblem(File file) {
        if (file == null || !file.exists()) {
            return "Choose an image first.";
        }
        if (file.length() < 54) {
            return "That file is too small to be a BMP.";
        }
        byte[] head = new byte[54];
        FileInputStream input = null;
        try {
            input = new FileInputStream(file);
            int read = 0;
            while (read < head.length) {
                int count = input.read(head, read, head.length - read);
                if (count < 0) {
                    break;
                }
                read += count;
            }
            if (read < 54 || head[0] != 'B' || head[1] != 'M') {
                return "Not a BMP: every splash reader on these boxes understands uncompressed BMP. "
                        + "Convert the picture to a 24-bit BMP first.";
            }
            int headerSize = intAt(head, 14);
            int width = intAt(head, 18);
            int height = Math.abs(intAt(head, 22));
            int bits = (head[28] & 0xFF) | ((head[29] & 0xFF) << 8);
            int compression = intAt(head, 30);
            if (headerSize < 40) {
                return "Unsupported BMP header (" + headerSize + " bytes).";
            }
            if (compression != 0) {
                return "The BMP is compressed (type " + compression + "); write an uncompressed one.";
            }
            if (bits != 24 && bits != 32) {
                return "The BMP is " + bits + "-bit; use 24-bit (or 32-bit) colour.";
            }
            if (width <= 0 || height <= 0) {
                return "The BMP reports no size.";
            }
            long expected = 54L + (long) width * height * (bits / 8);
            if (file.length() < expected) {
                return "The BMP is truncated: " + Ui.bytes(file.length()) + " for "
                        + width + "x" + height + " at " + bits + " bit.";
            }
            return null;
        } catch (IOException problem) {
            return "Cannot read the image: " + problem.getMessage();
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /** A one-line description for the chosen image. */
    public static String describe(File file) {
        String problem = bmpProblem(file);
        if (problem != null) {
            return problem;
        }
        byte[] head = new byte[30];
        FileInputStream input = null;
        try {
            input = new FileInputStream(file);
            input.read(head);
        } catch (IOException ignored) {
            return file.getName();
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignored) {
                }
            }
        }
        int width = intAt(head, 18);
        int height = Math.abs(intAt(head, 22));
        int bits = (head[28] & 0xFF) | ((head[29] & 0xFF) << 8);
        return width + "x" + height + " · " + bits + "-bit · " + Ui.bytes(file.length());
    }

    private static int intAt(byte[] data, int offset) {
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8)
                | ((data[offset + 2] & 0xFF) << 16) | ((data[offset + 3] & 0xFF) << 24);
    }

    /**
     * BMP/IMG files the user could flash, from the folders a TV can reach. The 8 MB cap keeps a
     * mis-tapped video out of the list; a splash partition is far smaller than that.
     */
    public static List<File> images(Context context) {
        List<File> images = new ArrayList<File>();
        File external = Environment.getExternalStorageDirectory();
        File[] folders = {
                new File(external, "Download/" + Wallpapers.FOLDER),
                new File(external, "Pictures"),
                new File(external, "Download"),
                new File(external, "DebloatTV"),
                external
        };
        for (File folder : folders) {
            File[] files = folder.listFiles();
            if (files == null) {
                continue;
            }
            for (File file : files) {
                if (!file.isFile()) {
                    continue;
                }
                String name = file.getName().toLowerCase(Locale.US);
                if (!name.endsWith(".bmp")) {
                    continue;
                }
                if (file.length() > 8L * 1024 * 1024 || file.length() < 54) {
                    continue;
                }
                if (!images.contains(file)) {
                    images.add(file);
                }
            }
        }
        return images;
    }

    /** Copies a chosen picture into the app's own folder so a later picker clean-up cannot lose it. */
    public static File keep(Context context, File source) {
        File folder = new File(context.getFilesDir(), "bootlogo");
        if (!folder.exists()) {
            folder.mkdirs();
        }
        File target = new File(folder, "logo.bmp");
        FileInputStream input = null;
        FileOutputStream output = null;
        try {
            input = new FileInputStream(source);
            output = new FileOutputStream(target);
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) > 0) {
                output.write(buffer, 0, count);
            }
        } catch (IOException problem) {
            android.util.Log.i("DebloatTV", "bootlogo: cannot keep image: " + problem);
            return source;
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignored) {
                }
            }
            if (output != null) {
                try {
                    output.close();
                } catch (IOException ignored) {
                }
            }
        }
        return target;
    }
}
