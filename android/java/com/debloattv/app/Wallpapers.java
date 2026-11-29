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

    private Wallpapers() {
    }

    public static List<File> scan(Context context) {
        List<File> found = new ArrayList<File>();
        File external = Environment.getExternalStorageDirectory();
        List<File> dirs = new ArrayList<File>();
        dirs.add(new File(external, "Pictures"));
        // Where the bundled samples are copied to, so the picker sees them immediately.
        dirs.add(new File(external, "Pictures/DebloatTV"));
        dirs.add(new File(external, "Download"));
        dirs.add(new File(external, "DCIM"));
        dirs.add(new File(external, "DCIM/Camera"));
        dirs.add(external);
        for (File dir : dirs) {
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
            File target = new File(context.getFilesDir(), "wallpaper.jpg");
            FileOutputStream out = new FileOutputStream(target);
            bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out);
            out.close();
            bitmap.recycle();
            new Store(context).setWallpaperPath(target.getAbsolutePath());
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

    /** Downloads a picture into app storage; returns the file or null when it could not be read. */
    public static File download(Context context, String address, String name) {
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
            File target = new File(cacheDir(context), name + ".jpg");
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
