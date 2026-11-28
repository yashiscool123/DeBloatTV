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
    /** Subfolder under Pictures so the copied samples never mix with the owner's photos. */
    public static final String FOLDER = "DebloatTV";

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

    /** Pictures/DebloatTV on shared storage, created on demand; null when it cannot be made. */
    public static File picturesDir() {
        try {
            File pictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
            File target = new File(pictures, FOLDER);
            if (target.exists() || target.mkdirs()) {
                return target;
            }
        } catch (Throwable problem) {
            Log.i(TAG, "bundled wallpapers: pictures folder " + problem);
        }
        return null;
    }

    /**
     * Copies every bundled picture into Pictures/DebloatTV, skipping files that already exist with
     * the same size. Returns the number copied, or -1 when the shared folder is not writable.
     */
    public static int copyToPictures(Context context) {
        File target = picturesDir();
        if (target == null) {
            return -1;
        }
        int copied = 0;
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
            } catch (Throwable problem) {
                Log.i(TAG, "bundled wallpapers: could not copy " + name + ": " + problem);
            }
        }
        if (copied > 0) {
            MediaScannerConnection.scanFile(context.getApplicationContext(),
                    new String[]{target.getAbsolutePath()}, null, null);
        }
        Log.i(TAG, "bundled wallpapers: copied " + copied + " to " + target.getAbsolutePath());
        return copied;
    }

    /** Wallpapers that are already in Pictures/DebloatTV. */
    public static int existingInPictures(Context context) {
        File dir = picturesDir();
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
