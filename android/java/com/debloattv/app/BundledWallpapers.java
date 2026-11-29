package com.debloattv.app;

import android.content.Context;
import android.media.MediaScannerConnection;
import android.os.Environment;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The sample wallpapers shipped inside the APK (assets/wallpapers, added by build.ps1 from the
 * project's Wallpapers folder). They can be copied into the device's own Pictures folder so the
 * gallery, the picture picker and the rotation folder can all use them like any other photo.
 */
public final class BundledWallpapers {

    public static final String ASSET_DIR = "wallpapers";
    /** The app's own wallpaper folder, Download/Wallpapers; see {@link Wallpapers#folder}. */
    public static final String FOLDER = Wallpapers.FOLDER;

    /** What a copy run achieved: where it wrote, how many pictures, and why it failed. */
    public static final class Result {
        public final int copied;
        public final int failed;
        public final File folder;
        public final String problem;

        Result(int copied, int failed, File folder, String problem) {
            this.copied = copied;
            this.failed = failed;
            this.folder = folder;
            this.problem = problem;
        }
    }

    private static final String TAG = "DebloatTV";

    private BundledWallpapers() {
    }

    public static List<String> names(Context context) {
        List<String> found = new ArrayList<String>();
        try {
            String[] listed = context.getAssets().list(ASSET_DIR);
            if (listed != null) {
                for (String name : listed) {
                    String lower = name.toLowerCase(Locale.US);
                    if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                            || lower.endsWith(".webp")) {
                        found.add(name);
                    }
                }
            }
        } catch (Throwable problem) {
            Log.i(TAG, "bundled wallpapers: " + problem);
        }
        Collections.sort(found);
        return found;
    }

    public static int count(Context context) {
        return names(context).size();
    }

    /** The app's wallpaper folder (Download/Wallpapers), created on demand; null when unwritable. */
    public static File picturesDir(Context context) {
        return Wallpapers.folder(context);
    }

    /**
     * Copies every bundled picture into the app's wallpaper folder, skipping files that already
     * exist with the same size. The {@link Result} carries the folder and the first real error, so
     * the screen can quote the OS instead of blaming a permission that is not the problem.
     */
    public static Result copyToPictures(Context context) {
        File target = picturesDir(context);
        if (target == null) {
            return new Result(0, 0, null, Wallpapers.folderProblem(context));
        }
        int copied = 0;
        int failed = 0;
        String problem = "";
        for (String name : names(context)) {
            File destination = new File(target, name);
            try {
                long sourceSize = sourceSize(context, name);
                if (destination.length() == sourceSize && destination.length() > 0) {
                    continue;
                }
                InputStream input = context.getAssets().open(ASSET_DIR + "/" + name);
                FileOutputStream out = new FileOutputStream(destination);
                byte[] buffer = new byte[32 * 1024];
                int read;
                while ((read = input.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                }
                out.close();
                input.close();
                copied++;
            } catch (Throwable error) {
                failed++;
                if (problem.length() == 0) {
                    String message = error.getMessage();
                    problem = message == null ? error.toString() : message;
                }
                Log.i(TAG, "bundled wallpapers: could not copy " + name + ": " + error);
            }
        }
        if (copied > 0) {
            MediaScannerConnection.scanFile(context.getApplicationContext(),
                    new String[]{target.getAbsolutePath()}, null, null);
        }
        Log.i(TAG, "bundled wallpapers: copied " + copied + ", failed " + failed
                + " in " + target.getAbsolutePath());
        return new Result(copied, failed, target, problem);
    }

    /** Wallpapers that are already in the app's wallpaper folder. */
    public static int existingInPictures(Context context) {
        File dir = picturesDir(context);
        if (dir == null) {
            return 0;
        }
        int found = 0;
        for (String name : names(context)) {
            File file = new File(dir, name);
            if (file.length() > 0) {
                found++;
            }
        }
        return found;
    }

    private static long sourceSize(Context context, String name) {
        InputStream input = null;
        try {
            input = context.getAssets().open(ASSET_DIR + "/" + name);
            long total = 0;
            byte[] buffer = new byte[32 * 1024];
            int read;
            while ((read = input.read(buffer)) > 0) {
                total += read;
            }
            return total;
        } catch (Throwable problem) {
            return -1;
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
