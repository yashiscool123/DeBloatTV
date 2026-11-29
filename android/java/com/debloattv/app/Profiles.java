package com.debloattv.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Environment;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Theme profile packages: one {@code .dtvtheme} file holding the whole home look and, when the
 * profile uses a picture, the picture itself.
 *
 * <p>Fire OS 5 has no document picker, so export and import both go through a folder the user can
 * reach over ADB or a file manager: {@code /sdcard/DebloatTV/themes}. The package is a plain ZIP with
 * {@code profile.txt} and an optional {@code wallpaper.jpg}, so it can be inspected or built by
 * hand.</p>
 */
public final class Profiles {

    private static final String EXTENSION = ".dtvtheme";
    private static final String PROFILE_ENTRY = "profile.txt";
    private static final String WALLPAPER_ENTRY = "wallpaper.jpg";

    private Profiles() {
    }

    public static File folder() {
        File dir = new File(Environment.getExternalStorageDirectory(), "DebloatTV/themes");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    /** The two profiles that always exist, plus whatever the user saved or imported. */
    public static List<ThemeProfile> all(Store store) {
        List<ThemeProfile> list = new ArrayList<ThemeProfile>();
        ThemeProfile current = store.profile(ThemeProfile.CURRENT_NAME);
        list.add(current != null ? current : ThemeProfile.capture(store, ThemeProfile.CURRENT_NAME));
        list.add(milky());
        for (ThemeProfile profile : stored(store)) {
            if (!ThemeProfile.CURRENT_NAME.equals(profile.name)
                    && !ThemeProfile.MILKY_NAME.equals(profile.name)) {
                list.add(profile);
            }
        }
        return list;
    }

    private static List<ThemeProfile> stored(Store store) {
        List<ThemeProfile> profiles = new ArrayList<ThemeProfile>();
        for (String text : store.profileTexts()) {
            profiles.add(ThemeProfile.fromText(text, ThemeProfile.CURRENT_NAME));
        }
        Collections.sort(profiles, new Comparator<ThemeProfile>() {
            @Override
            public int compare(ThemeProfile a, ThemeProfile b) {
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return profiles;
    }

    public static void save(Store store, ThemeProfile profile) {
        Set<String> texts = new HashSet<String>();
        for (ThemeProfile existing : stored(store)) {
            if (!existing.name.equalsIgnoreCase(profile.name)) {
                texts.add(existing.toText());
            }
        }
        texts.add(profile.toText());
        store.setProfileTexts(texts);
    }

    /** The first run of the profile screen makes the current look a profile, as asked for. */
    public static ThemeProfile seedCurrent(Store store) {
        ThemeProfile existing = store.profile(ThemeProfile.CURRENT_NAME);
        if (existing != null) {
            return existing;
        }
        ThemeProfile captured = ThemeProfile.capture(store, ThemeProfile.CURRENT_NAME);
        save(store, captured);
        return captured;
    }

    public static void delete(Store store, String name) {
        Set<String> texts = new HashSet<String>();
        for (ThemeProfile existing : stored(store)) {
            if (!existing.name.equalsIgnoreCase(name)) {
                texts.add(existing.toText());
            }
        }
        store.setProfileTexts(texts);
    }

    /** Black wallpaper, white milk glass: the built-in high-contrast alternative. */
    public static ThemeProfile milky() {
        ThemeProfile profile = new ThemeProfile();
        profile.name = ThemeProfile.MILKY_NAME;
        profile.background = Color.rgb(0, 0, 0);
        profile.accent = Color.rgb(245, 246, 250);
        profile.mode = Store.MODE_PICTURE;
        profile.gradient = Gradient.format(Gradient.defaults(Color.rgb(0, 0, 0),
                Color.rgb(18, 18, 22)));
        profile.angle = 45;
        profile.glass = ThemeProfile.GLASS_MILK;
        profile.solidWallpaper = Color.rgb(0, 0, 0);
        profile.clock = true;
        profile.weather = true;
        profile.builtIn = true;
        return profile;
    }

    /** Applies a profile, writing its wallpaper into the app's own storage first. */
    public static String apply(Context context, Store store, ThemeProfile profile) {
        byte[] wallpaper = profile.wallpaper;
        if (wallpaper == null && profile.solidWallpaper != 0) {
            wallpaper = solidPicture(profile.solidWallpaper);
        }
        profile.applyTo(store);
        if (wallpaper != null && wallpaper.length > 0) {
            try {
                File target = new File(context.getFilesDir(), "wallpaper.jpg");
                FileOutputStream out = new FileOutputStream(target);
                out.write(wallpaper);
                out.close();
                store.setWallpaperPath(target.getAbsolutePath());
                store.setWallpaperMode(Store.MODE_PICTURE);
            } catch (Throwable problem) {
                return "Profile applied, but the wallpaper could not be written: " + problem;
            }
        }
        // A profile with no picture must not leave the previous wallpaper behind in picture mode.
        if (wallpaper == null && !Store.MODE_PICTURE.equals(profile.mode)) {
            Wallpapers.clear(context);
        }
        return null;
    }

    /** Writes the selected profile to the export folder; returns the file path or an error. */
    public static String export(Context context, Store store, ThemeProfile profile) {
        File dir = folder();
        if (!dir.isDirectory()) {
            return "Could not create " + dir.getAbsolutePath()
                    + " (shared storage needs to be mounted).";
        }
        File target = new File(dir, profile.slug() + EXTENSION);
        byte[] wallpaper = profile.wallpaper;
        if (wallpaper == null) {
            wallpaper = readCurrentWallpaper(store, profile);
        }
        try {
            ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(target));
            zip.putNextEntry(new ZipEntry(PROFILE_ENTRY));
            zip.write(profile.toText().getBytes("UTF-8"));
            zip.closeEntry();
            if (wallpaper != null && wallpaper.length > 0) {
                zip.putNextEntry(new ZipEntry(WALLPAPER_ENTRY));
                zip.write(wallpaper);
                zip.closeEntry();
            }
            zip.close();
            android.util.Log.i("DebloatTV", "profile: exported " + profile.name + " -> "
                    + target.getAbsolutePath() + " (" + target.length() + " bytes)");
            return target.getAbsolutePath();
        } catch (Throwable problem) {
            return "Export failed: " + problem;
        }
    }

    /** Reads one package. Throws with a plain reason when the file is not a profile. */
    public static ThemeProfile read(File file) throws Exception {
        String text = null;
        byte[] wallpaper = null;
        ZipInputStream zip = new ZipInputStream(new FileInputStream(file));
        ZipEntry entry;
        while ((entry = zip.getNextEntry()) != null) {
            if (PROFILE_ENTRY.equals(entry.getName())) {
                text = new String(readAll(zip), "UTF-8");
            } else if (WALLPAPER_ENTRY.equals(entry.getName())) {
                wallpaper = readAll(zip);
            }
            zip.closeEntry();
        }
        zip.close();
        if (text == null) {
            throw new Exception("no " + PROFILE_ENTRY + " inside " + file.getName());
        }
        String fallback = file.getName();
        if (fallback.endsWith(EXTENSION)) {
            fallback = fallback.substring(0, fallback.length() - EXTENSION.length());
        }
        ThemeProfile profile = ThemeProfile.fromText(text, fallback);
        profile.wallpaper = wallpaper;
        return profile;
    }

    public static List<File> packages() {
        File[] files = folder().listFiles();
        List<File> found = new ArrayList<File>();
        if (files == null) {
            return found;
        }
        for (File file : files) {
            if (file.isFile() && file.getName().endsWith(EXTENSION)) {
                found.add(file);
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

    private static byte[] readAll(InputStream input) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = input.read(buffer)) > 0) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static byte[] readCurrentWallpaper(Store store, ThemeProfile profile) {
        if (!Store.MODE_PICTURE.equals(profile.mode)) {
            return null;
        }
        String path = store.wallpaperPath();
        if (path == null || path.length() == 0) {
            return null;
        }
        File file = new File(path);
        if (!file.exists()) {
            return null;
        }
        try {
            byte[] bytes = new byte[(int) file.length()];
            FileInputStream in = new FileInputStream(file);
            int read = 0;
            while (read < bytes.length) {
                int step = in.read(bytes, read, bytes.length - read);
                if (step <= 0) {
                    break;
                }
                read += step;
            }
            in.close();
            return bytes;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static byte[] solidPicture(int colour) {
        try {
            Bitmap bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(colour);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out);
            bitmap.recycle();
            return out.toByteArray();
        } catch (Throwable ignored) {
            return null;
        }
    }
}
