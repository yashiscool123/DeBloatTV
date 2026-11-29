package com.debloattv.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Wallpaper handling without a document picker (Fire OS 5 has none): scan the usual folders, copy
 * the chosen picture into app storage, downscale it, and remember the path in {@link Store}.
 */
public final class Wallpapers {

    /** Public folder the app keeps its own pictures in: Download/Wallpapers. */
    public static final String FOLDER = "Wallpapers";

    private Wallpapers() {
    }

    /**
     * The app's wallpaper folder: {@code Download/Wallpapers}, so every picture the app writes is
     * visible in a file manager, the TV gallery and the rotation picker instead of hiding under the
     * package's own directory. When the firmware refuses writes to Download (Android 11+ without
     * all-files access) it falls back to the app-specific external folder, which needs no
     * permission, and {@link #usingPublicFolder(Context)} tells the UI which one it got.
     */
    public static File folder(Context context) {
        try {
            File downloads = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS);
            File target = new File(downloads, FOLDER);
            if (!target.exists() && !target.mkdirs()) {
                android.util.Log.i("DebloatTV", "wallpapers: cannot create " + target);
            } else if (target.canWrite()) {
                return target;
            }
        } catch (Throwable problem) {
            android.util.Log.i("DebloatTV", "wallpapers: public folder failed: " + problem);
        }
        File own = context.getExternalFilesDir(null);
        File fallback = new File(own == null ? context.getFilesDir() : own, FOLDER);
        if (fallback.exists() || fallback.mkdirs()) {
            android.util.Log.i("DebloatTV", "wallpapers: using app folder " + fallback);
            return fallback;
        }
        return null;
    }

    /** True when {@link #folder(Context)} resolved to Download/Wallpapers, not the app's own folder. */
    public static boolean usingPublicFolder(Context context) {
        File dir = folder(context);
        if (dir == null) {
            return false;
        }
        try {
            String downloads = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS).getAbsolutePath();
            return dir.getAbsolutePath().startsWith(downloads);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Why no wallpaper folder could be created, quoted in the UI. */
    public static String folderProblem(Context context) {
        String problem = storageProblem(context);
        return "Download/" + FOLDER + " could not be created"
                + (problem.length() == 0 ? "" : ". " + problem);
    }

    public static List<File> scan(Context context) {
        List<File> found = new ArrayList<File>();
        List<File> dirs = new ArrayList<File>();
        for (File volume : volumes(context)) {
            dirs.add(new File(volume, "Pictures"));
            // Where the app's own wallpapers live, so the picker sees them immediately.
            dirs.add(new File(volume, "Download/" + FOLDER));
            dirs.add(new File(volume, "Download"));
            dirs.add(new File(volume, "DCIM"));
            dirs.add(new File(volume, "DCIM/Camera"));
            dirs.add(volume);
        }
        dirs.add(folder(context));
        for (File dir : dirs) {
            if (dir == null) {
                continue;
            }
            File[] files = dir.listFiles();
            if (files == null) {
                continue;
            }
            for (File file : files) {
                if (!file.isFile()) {
                    continue;
                }
                String name = file.getName().toLowerCase(Locale.US);
                if (name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png")
                        || name.endsWith(".webp") || name.endsWith(".bmp")) {
                    if (!found.contains(file)) {
                        found.add(file);
                    }
                }
            }
        }
        Collections.sort(found, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        return found;
    }

    /**
     * True when folders on shared storage can actually be listed and their files opened.
     *
     * <p>Android 11+ hides every folder outside the app's own one behind MANAGE_EXTERNAL_STORAGE; a
     * runtime READ_EXTERNAL_STORAGE grant does not replace it, and on Android 13+ it no longer
     * grants picture access either. Fire OS 5 (API 22) hands the permission out at install, so the
     * check passes there without a dialog.</p>
     */
    public static boolean storageGranted(Context context) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                return Environment.isExternalStorageManager();
            }
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                return context.getPackageManager().checkPermission(
                        android.Manifest.permission.READ_EXTERNAL_STORAGE, context.getPackageName())
                        == android.content.pm.PackageManager.PERMISSION_GRANTED;
            }
            return true;
        } catch (Throwable problem) {
            android.util.Log.i("DebloatTV", "wallpapers: storage state unavailable: " + problem);
            return false;
        }
    }

    /** Why shared folders cannot be listed, or "" when they can. Shown verbatim, not softened. */
    public static String storageProblem(Context context) {
        if (storageGranted(context)) {
            return "";
        }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            return "Shared storage needs all-files access (MANAGE_EXTERNAL_STORAGE). Grant it in the "
                    + "system screen this button opens, or from a computer: adb shell appops set "
                    + context.getPackageName() + " MANAGE_EXTERNAL_STORAGE allow";
        }
        return "The storage permission is not granted, so no folder outside the app can be read";
    }

    /**
     * Storage volumes a picker may browse: internal storage first, then memory cards and USB drives.
     * Fire OS mounts removable media under /mnt, Android TV under /storage, so both are probed
     * instead of hard-coding one layout.
     */
    public static List<File> volumes(Context context) {
        List<File> found = new ArrayList<File>();
        try {
            addVolume(found, Environment.getExternalStorageDirectory());
        } catch (Throwable problem) {
            android.util.Log.i("DebloatTV", "wallpapers: no external storage: " + problem);
        }
        try {
            File[] dirs = context.getExternalFilesDirs(null);
            if (dirs != null) {
                for (File dir : dirs) {
                    File volume = dir;
                    // /storage/XXXX-XXXX/Android/data/<package>/files -> /storage/XXXX-XXXX
                    for (int i = 0; i < 4 && volume != null; i++) {
                        volume = volume.getParentFile();
                    }
                    addVolume(found, volume);
                }
            }
        } catch (Throwable problem) {
            android.util.Log.i("DebloatTV", "wallpapers: volume scan: " + problem);
        }
        addChildren(found, new File("/storage"));
        addChildren(found, new File("/mnt"));
        return found;
    }

    public static boolean isVolume(Context context, File dir) {
        if (dir == null) {
            return false;
        }
        for (File volume : volumes(context)) {
            if (volume.getAbsolutePath().equals(dir.getAbsolutePath())) {
                return true;
            }
        }
        return false;
    }

    private static void addVolume(List<File> found, File volume) {
        if (volume == null) {
            return;
        }
        String path = volume.getAbsolutePath();
        for (File known : found) {
            if (known.getAbsolutePath().equals(path)) {
                return;
            }
        }
        if (volume.isDirectory()) {
            found.add(volume);
        }
    }

    /** Mounted volumes inside /storage or /mnt that this app can actually list. */
    private static void addChildren(List<File> found, File parent) {
        File[] children = parent.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            String name = child.getName();
            if (!child.isDirectory() || name.startsWith(".")
                    || name.equals("emulated") || name.equals("self") || name.equals("shell")
                    || name.equals("secure") || name.equals("asec") || name.equals("obb")
                    || name.equals("media_rw") || name.equals("runtime") || name.equals("user")
                    || name.equals("expand") || name.equals("sdcard0")) {
                continue;
            }
            if (child.listFiles() == null) {
                continue;
            }
            addVolume(found, child);
        }
    }

    /** Copies and downscales one picture into app storage. Returns null on success, else a reason. */
    public static String use(Context context, File source) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(source.getAbsolutePath(), bounds);
            int sample = 1;
            int longest = Math.max(bounds.outWidth, bounds.outHeight);
            while (longest / sample > 1920) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            Bitmap bitmap = BitmapFactory.decodeFile(source.getAbsolutePath(), options);
            if (bitmap == null) {
                return "could not decode " + source.getName();
            }
            File dir = folder(context);
            if (dir == null) {
                bitmap.recycle();
                return folderProblem(context);
            }
            File target = new File(dir, "wallpaper.jpg");
            FileOutputStream out = new FileOutputStream(target);
            bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out);
            out.close();
            bitmap.recycle();
            new Store(context).setWallpaperPath(target.getAbsolutePath());
            try {
                android.media.MediaScannerConnection.scanFile(context.getApplicationContext(),
                        new String[]{target.getAbsolutePath()}, null, null);
            } catch (Throwable ignored) {
            }
            android.util.Log.i("DebloatTV", "wallpapers: using " + target.getAbsolutePath());
            return null;
        } catch (Throwable problem) {
            String message = problem.getMessage();
            return message == null ? problem.toString() : message;
        }
    }

    /** Every picture inside a folder and its subfolders, sorted by name (rotation sources). */
    public static List<File> picturesIn(File folder) {
        List<File> found = new ArrayList<File>();
        collect(folder, found, 0);
        Collections.sort(found, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getAbsolutePath().compareToIgnoreCase(b.getAbsolutePath());
            }
        });
        return found;
    }

    private static void collect(File folder, List<File> out, int depth) {
        if (folder == null || depth > 4) {
            return;
        }
        File[] files = folder.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file.isDirectory()) {
                collect(file, out, depth + 1);
            } else if (isPicture(file)) {
                out.add(file);
            }
        }
    }

    public static boolean isPicture(File file) {
        String name = file.getName().toLowerCase(Locale.US);
        return name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png")
                || name.endsWith(".webp") || name.endsWith(".bmp");
    }

    /** Folder for pictures downloaded from the wallpaper service. */
    public static File cacheDir(Context context) {
        File dir = new File(context.getFilesDir(), "wallpapers");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    /** Downloads a picture into the app's wallpaper folder; null when it could not be read. */
    public static File download(Context context, String address, String name) {
        File dir = folder(context);
        return fetch(context, address, name, dir == null ? cacheDir(context) : dir);
    }

    /** Downloads into the app's own cache only, where thumbnails belong; null on failure. */
    public static File downloadCached(Context context, String address, String name) {
        return fetch(context, address, name, cacheDir(context));
    }

    private static File fetch(Context context, String address, String name, File dir) {
        java.net.HttpURLConnection connection = null;
        try {
            connection = (java.net.HttpURLConnection) new java.net.URL(address).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setRequestProperty("User-Agent", "DebloatTV/1.4");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                android.util.Log.i("DebloatTV", "wallpaper: HTTP " + status + " for " + address);
                return null;
            }
            File target = new File(dir, name + ".jpg");
            java.io.InputStream input = connection.getInputStream();
            FileOutputStream out = new FileOutputStream(target);
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = input.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            out.close();
            input.close();
            return target.length() > 0 ? target : null;
        } catch (Throwable problem) {
            android.util.Log.i("DebloatTV", "wallpaper: download failed " + problem);
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** Decodes one file small enough for a 1 GB TV, or null. */
    public static Bitmap loadFile(String path) {
        if (path == null || path.length() == 0 || !new File(path).exists()) {
            return null;
        }
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int sample = 1;
            while (bounds.outWidth / sample > 1280) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, options);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** The stored wallpaper, decoded small enough for a 1 GB TV. Null when none is set. */
    public static Bitmap load(Context context) {
        String path = new Store(context).wallpaperPath();
        if (path.length() == 0 || !new File(path).exists()) {
            return null;
        }
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int sample = 1;
            while (bounds.outWidth / sample > 1280) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, options);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * The picture's own average colour, sampled on a coarse grid.
     *
     * <p>Used to tint the home scrim with the wallpaper instead of an unrelated flat colour, so the
     * background keeps a similar hue while the foreground is measured against the result. Never
     * allocates a scaled copy: it reads the bitmap the home is already showing.</p>
     */
    public static int averageColour(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled() || bitmap.getWidth() == 0
                || bitmap.getHeight() == 0) {
            return Theme.DEFAULT_BACKGROUND;
        }
        int stepX = Math.max(1, bitmap.getWidth() / 48);
        int stepY = Math.max(1, bitmap.getHeight() / 27);
        long red = 0;
        long green = 0;
        long blue = 0;
        int counted = 0;
        for (int y = 0; y < bitmap.getHeight(); y += stepY) {
            for (int x = 0; x < bitmap.getWidth(); x += stepX) {
                int pixel = bitmap.getPixel(x, y);
                if (((pixel >>> 24) & 0xFF) < 128) {
                    continue;
                }
                red += (pixel >> 16) & 0xFF;
                green += (pixel >> 8) & 0xFF;
                blue += pixel & 0xFF;
                counted++;
            }
        }
        if (counted == 0) {
            return Theme.DEFAULT_BACKGROUND;
        }
        return 0xFF000000 | ((int) (red / counted) << 16)
                | ((int) (green / counted) << 8) | (int) (blue / counted);
    }

    public static void clear(Context context) {
        Store store = new Store(context);
        String path = store.wallpaperPath();
        if (path.length() > 0) {
            //noinspection ResultOfMethodCallIgnored
            new File(path).delete();
        }
        store.setWallpaperPath("");
    }
}
