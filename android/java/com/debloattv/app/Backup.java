package com.debloattv.app;

import android.os.Environment;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Full settings snapshots, so every change can be undone.
 *
 * <p>A backup is every preference the app stores, one {@code type|key|value} line each, written to
 * {@code /sdcard/DebloatTV/backups/}. It is taken automatically before an action that changes more
 * than the current screen (stock-launcher disable, boot-logo write, profile apply, home reset), and
 * on demand from the System section. Restoring replaces the whole preference file in one commit,
 * which is why the screen warns before it does so.</p>
 */
public final class Backup {

    private Backup() {
    }

    public static File folder() {
        File folder = new File(Environment.getExternalStorageDirectory(), "DebloatTV/backups");
        if (!folder.exists()) {
            folder.mkdirs();
        }
        return folder;
    }

    /** Writes a snapshot and returns the file, or null when shared storage refused the write. */
    public static File save(Store store, String label) {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File file = new File(folder(), "settings-" + stamp + ".txt");
        FileOutputStream stream = null;
        try {
            stream = new FileOutputStream(file);
            OutputStreamWriter writer = new OutputStreamWriter(stream, "UTF-8");
            writer.write("# DeBloatTV settings backup\n");
            writer.write("# " + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                    .format(new Date()) + "  ·  " + (label == null ? "" : label) + "\n");
            for (Map.Entry<String, String> entry : store.snapshot().entrySet()) {
                writer.write(entry.getKey() + "=" + entry.getValue() + "\n");
            }
            writer.close();
            return file.length() > 0 ? file : null;
        } catch (Exception problem) {
            android.util.Log.i("DebloatTV", "backup: failed: " + problem);
            try {
                if (stream != null) {
                    stream.close();
                }
            } catch (IOException ignored) {
            }
            return null;
        }
    }

    /**
     * Safety copy taken right before a change. Never throws: a missing backup is reported to the
     * caller through the return value and the action can still be cancelled by the UI.
     */
    public static File safety(Store store, String reason) {
        File file = save(store, "before " + reason);
        android.util.Log.i("DebloatTV", "backup: " + (file == null ? "FAILED" : file.getName())
                + " before " + reason);
        return file;
    }

    /** Snapshots, newest first. */
    public static List<File> list() {
        List<File> files = new ArrayList<File>();
        File[] found = folder().listFiles();
        if (found == null) {
            return files;
        }
        for (File file : found) {
            if (file.isFile() && file.getName().endsWith(".txt") && file.length() > 0) {
                files.add(file);
            }
        }
        java.util.Collections.sort(files, new java.util.Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return b.getName().compareTo(a.getName());
            }
        });
        return files;
    }

    /** Reads a backup's header and count, without applying anything. */
    public static String describe(File file) {
        int count = read(file).size();
        String stamp = new SimpleDateFormat("d MMM HH:mm", Locale.US)
                .format(new Date(file.lastModified()));
        return stamp + "  ·  " + count + " settings  ·  " + Ui.bytes(file.length());
    }

    public static Map<String, String> read(File file) {
        Map<String, String> data = new LinkedHashMap<String, String>();
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.length() == 0 || line.startsWith("#")) {
                    continue;
                }
                int split = line.indexOf('=');
                if (split <= 0) {
                    continue;
                }
                data.put(line.substring(0, split), line.substring(split + 1));
            }
        } catch (Exception problem) {
            android.util.Log.i("DebloatTV", "backup: cannot read " + file + ": " + problem);
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException ignored) {
                }
            }
        }
        return data;
    }

    /** Puts a backup's settings back. Returns the number of settings written. */
    public static int restore(Store store, File file) {
        Map<String, String> data = read(file);
        store.restore(data);
        android.util.Log.i("DebloatTV", "backup: restored " + data.size() + " settings from "
                + file.getName());
        return data.size();
    }

    public static boolean delete(File file) {
        return file != null && file.isFile() && file.delete();
    }
}
