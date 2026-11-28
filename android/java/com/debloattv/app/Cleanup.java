package com.debloattv.app;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Environment;
import android.os.StatFs;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Finds the files worth reclaiming and deletes them, through the shell when a plain app may not. */
public final class Cleanup {

    public static final String INSTALLERS = "Installers";
    public static final String BACKUPS = "Backups";
    public static final String APP_CACHE = "App caches";
    public static final String DOWNLOADS = "Download folder";

    public static final class FileItem {
        public final File file;
        public final long size;
        public final String category;

        FileItem(File file, long size, String category) {
            this.file = file;
            this.size = size;
            this.category = category;
        }

        public String label() {
            return file.getName() + "  ·  " + Ui.bytes(size);
        }
    }

    private Cleanup() {
    }

    public static long freeBytes() {
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getAbsolutePath());
            return stat.getAvailableBytes();
        } catch (Exception e) {
            return -1;
        }
    }

    public static long availableRam(Context context) {
        try {
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            manager.getMemoryInfo(info);
            return info.availMem;
        } catch (Exception e) {
            return -1;
        }
    }

    public static List<FileItem> scan() {
        Map<String, FileItem> found = new LinkedHashMap<String, FileItem>();
        File storage = Environment.getExternalStorageDirectory();
        if (storage == null) {
            return new ArrayList<FileItem>();
        }

        collect(found, new File(storage, "Download"), DOWNLOADS, 2, true);
        collect(found, storage, INSTALLERS, 3, false);
        collect(found, new File(storage, "Download"), BACKUPS, 3, false);
        File androidData = new File(storage, "Android/data");
        File[] apps = androidData.listFiles();
        if (apps != null) {
            for (File app : apps) {
                File cache = new File(app, "cache");
                if (!cache.isDirectory()) {
                    continue;
                }
                long size = sizeOf(cache);
                if (size > 0) {
                    found.put(cache.getAbsolutePath(), new FileItem(cache, size, APP_CACHE));
                }
            }
        }
        return new ArrayList<FileItem>(found.values());
    }

    private static void collect(Map<String, FileItem> found, File root, String category, int maxDepth,
                                boolean includeAll) {
        walk(found, root, category, maxDepth, includeAll, 0);
    }

    private static void walk(Map<String, FileItem> found, File file, String category, int maxDepth,
                             boolean includeAll, int depth) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isFile()) {
            if (includeAll || matches(file.getName())) {
                found.put(file.getAbsolutePath(), new FileItem(file, file.length(), category));
            }
            return;
        }
        if (depth >= maxDepth) {
            return;
        }
        File[] children = file.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            // App-private shared dirs belong to the "App caches" category and to no other.
            if (!includeAll && child.isDirectory() && child.getAbsolutePath().contains("/Android/")) {
                continue;
            }
            walk(found, child, category, maxDepth, includeAll, depth + 1);
        }
    }

    private static boolean matches(String name) {
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".apk") || lower.endsWith(".apk123") || lower.endsWith(".xapk")
                || lower.endsWith(".apks") || lower.endsWith(".zip")
                || lower.endsWith(".tmb") || lower.endsWith(".bak") || lower.endsWith(".backup");
    }

    public static long sizeOf(File file) {
        if (file == null || !file.exists()) {
            return 0;
        }
        if (file.isFile()) {
            return file.length();
        }
        File[] children = file.listFiles();
        if (children == null) {
            return 0;
        }
        long total = 0;
        for (File child : children) {
            total += sizeOf(child);
        }
        return total;
    }

    /** Deletes the file or directory; falls back to the shell when the app lacks the permission. */
    public static boolean delete(Shell shell, File file) {
        boolean done = deleteRecursive(file);
        if (!file.exists()) {
            return true;
        }
        if (shell != null && shell.available()) {
            String quoted = file.getAbsolutePath().replace("'", "'\\''");
            shell.run("rm -rf '" + quoted + "'");
            return !file.exists();
        }
        return done && !file.exists();
    }

    private static boolean deleteRecursive(File file) {
        if (file == null || !file.exists()) {
            return true;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        return file.delete();
    }
}
