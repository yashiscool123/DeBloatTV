package com.debloattv.app;

import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * Current weather for the home screen. Fire TV has no GPS, so the location comes from the public
 * IP (ip-api, then ipapi.co as a fallback) and the temperature from Open-Meteo. No API key.
 */
public final class Weather {

    public interface Callback {
        void onWeather(Result result);

        void onError(String message);
    }

    public static final class Result {
        public String city = "";
        public double temperature;
        public String condition = "";
        public int code;

        public String line() {
            return Math.round(temperature) + "°C";
        }
    }

    private static final String TAG = "DebloatTV";

    private Weather() {
    }

    public static void load(final Callback callback) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Place place = locate();
                    if (place == null) {
                        callback.onError("location unavailable");
                        return;
                    }
                    Result result = fetch(place);
                    if (result == null) {
                        callback.onError("weather unavailable");
                        return;
                    }
                    callback.onWeather(result);
                } catch (Throwable problem) {
                    Log.i(TAG, "weather: " + problem);
                    callback.onError(problem.getMessage() == null ? "weather failed" : problem.getMessage());
                }
            }
        }, "dtv-weather").start();
    }

    /** One resolved location, so no state is shared between the fetch thread and the UI. */
    private static final class Place {
        final double latitude;
        final double longitude;
        final String city;

        Place(double latitude, double longitude, String city) {
            this.latitude = latitude;
            this.longitude = longitude;
            this.city = city;
        }
    }

    private static Place locate() {
        String body = get("http://ip-api.com/json/?fields=status,city,lat,lon");
        try {
            if (body != null) {
                JSONObject json = new JSONObject(body);
                if ("success".equals(json.optString("status"))) {
                    return new Place(json.getDouble("lat"), json.getDouble("lon"),
                            json.optString("city", ""));
                }
            }
        } catch (Throwable ignored) {
        }

        body = get("https://ipapi.co/json/");
        try {
            if (body != null) {
                JSONObject json = new JSONObject(body);
                if (json.has("latitude")) {
                    return new Place(json.getDouble("latitude"), json.getDouble("longitude"),
                            json.optString("city", ""));
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Result fetch(Place place) {
        String url = String.format(Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                        + "&current_weather=true&temperature_unit=celsius",
                place.latitude, place.longitude);
        String body = get(url);
        if (body == null) {
            return null;
        }
        try {
            JSONObject json = new JSONObject(body);
            JSONObject current = json.optJSONObject("current_weather");
            if (current == null) {
                return null;
            }
            Result result = new Result();
            result.temperature = current.getDouble("temperature");
            result.code = current.optInt("weathercode", 0);
            result.condition = describe(result.code);
            result.city = place.city;
            return result;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String describe(int code) {
        if (code == 0) {
            return "Clear";
        }
        if (code <= 3) {
            return "Partly cloudy";
        }
        if (code == 45 || code == 48) {
            return "Fog";
        }
        if (code >= 51 && code <= 57) {
            return "Drizzle";
        }
        if (code >= 61 && code <= 67) {
            return "Rain";
        }
        if (code >= 71 && code <= 77) {
            return "Snow";
        }
        if (code >= 80 && code <= 82) {
            return "Showers";
        }
        if (code >= 85 && code <= 86) {
            return "Snow showers";
        }
        if (code >= 95) {
            return "Thunderstorm";
        }
        return "Cloudy";
    }

    private static String get(String address) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(8000);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "DebloatTV/1.1");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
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
            Log.i(TAG, "weather: " + address + " -> " + problem);
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }
}
