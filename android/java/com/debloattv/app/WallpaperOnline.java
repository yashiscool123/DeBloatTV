package com.debloattv.app;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Wallpaper suggestions from Wallhaven's public JSON API. No key, no account: a category maps to a
 * search term, and the reply gives both a thumbnail and the full-size picture for the clean home.
 */
public final class WallpaperOnline {

    public interface Callback {
        void onSuggestions(List<Suggestion> suggestions);

        void onError(String message);
    }

    public static final class Suggestion {
        public String id = "";
        public String thumbnail = "";
        public String image = "";
        public String category = "";
    }

    public static final String DEFAULT_CATEGORY = "Nature";

    public static final String[] CATEGORIES = {
            "Nature", "Space", "Abstract", "City", "Minimal", "Anime"
    };

    private static final String TAG = "DebloatTV";

    private WallpaperOnline() {
    }

    /** The API query for a human category name. Keep SFW only. */
    public static String query(String category) {
        String clean = category == null ? "" : category.trim().toLowerCase(Locale.US);
        if (clean.length() == 0) {
            clean = "nature";
        }
        return "https://wallhaven.cc/api/v1/search?q=" + java.net.URLEncoder.encode(clean)
                + "&categories=111&purity=100&sorting=random&atleast=1920x1080";
    }

    /** Fetches a handful of suggestions for the category on a background thread. */
    public static void suggest(final String category, final Callback callback) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String body = get(query(category));
                    if (body == null) {
                        callback.onError("the wallpaper service did not answer");
                        return;
                    }
                    JSONArray data = new JSONObject(body).optJSONArray("data");
                    if (data == null || data.length() == 0) {
                        callback.onError("no wallpapers for " + category + " right now");
                        return;
                    }
                    List<Suggestion> out = new ArrayList<Suggestion>();
                    for (int i = 0; i < data.length() && out.size() < 6; i++) {
                        JSONObject entry = data.optJSONObject(i);
                        if (entry == null) {
                            continue;
                        }
                        Suggestion item = new Suggestion();
                        item.id = entry.optString("id");
                        item.image = entry.optString("path");
                        JSONObject thumbs = entry.optJSONObject("thumbs");
                        item.thumbnail = thumbs == null ? item.image : thumbs.optString("large");
                        item.category = category;
                        if (item.image.length() > 0) {
                            out.add(item);
                        }
                    }
                    if (out.isEmpty()) {
                        callback.onError("no wallpapers for " + category + " right now");
                        return;
                    }
                    callback.onSuggestions(out);
                } catch (Throwable problem) {
                    Log.i(TAG, "wallpaper: suggest " + problem);
                    callback.onError("wallpaper service failed: " + problem);
                }
            }
        }, "dtv-wallpaper").start();
    }

    /** Downloads one suggestion into app storage; null when it failed. */
    public static File download(android.content.Context context, Suggestion suggestion) {
        if (suggestion == null || suggestion.image.length() == 0) {
            return null;
        }
        return Wallpapers.download(context, suggestion.image, "online-" + suggestion.id);
    }

    /** A tiny bitmap loader for the thumbnail row, with its own thread per picture. */
    public static void thumbnail(final android.content.Context context, final String address,
                                 final Thumb callback) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final android.graphics.Bitmap bitmap = Wallpapers.loadFile(
                        downloadThumb(context, address));
                callback.onThumb(bitmap);
            }
        }, "dtv-thumb").start();
    }

    public interface Thumb {
        void onThumb(android.graphics.Bitmap bitmap);
    }

    /** Thumbnails are small, so they get their own long-lived cache files. */
    private static String downloadThumb(android.content.Context context, String address) {
        if (address == null || address.length() == 0) {
            return null;
        }
        try {
            File cached = new File(Wallpapers.cacheDir(context), "thumb-" + hash(address) + ".jpg");
            if (cached.length() > 0) {
                return cached.getAbsolutePath();
            }
            File downloaded = Wallpapers.downloadCached(context, address, "thumb-" + hash(address));
            return downloaded == null ? null : downloaded.getAbsolutePath();
        } catch (Throwable problem) {
            return null;
        }
    }

    private static String hash(String value) {
        return Integer.toHexString(value.hashCode());
    }

    private static String get(String address) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(12000);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "DebloatTV/1.4");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                Log.i(TAG, "wallpaper: HTTP " + status);
                return null;
            }
            InputStream input = connection.getInputStream();
            BufferedReader reader = new BufferedReader(new InputStreamReader(input, "UTF-8"));
            StringBuilder builder = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                builder.append(line);
            }
            reader.close();
            return builder.toString();
        } catch (Throwable problem) {
            Log.i(TAG, "wallpaper: " + address + " -> " + problem);
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }
}
