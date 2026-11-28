package com.debloattv.app;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Clean, Apple TV style home screen: your wallpaper, your name, a large clock and the current
 * weather from your public IP, above a row of your own apps. Colours and wallpaper come from the
 * theme editor ({@link ThemeActivity}).
 *
 * <p>It registers for {@code CATEGORY_HOME}: Android TV / Google TV offer it as a launcher, while
 * Fire OS keeps its own launcher. The screen says so instead of pretending otherwise.</p>
 */
public class HomeActivity extends Activity {

    private static final String SELF = "com.debloattv.app";
    private static final int MAX_APPS = 200;
    private static final int TILE_LABEL = 0xFFEDEEF2;

    private final Handler ticks = new Handler();
    private Store store;

    private FrameLayout root;
    private View scrim;
    private ImageView wallpaper;
    private TextView clock;
    private TextView date;
    private TextView greeting;
    private TextView temperature;
    private TextView condition;
    private TextView city;
    private TextView weatherNote;
    private TextView appsLabel;
    private TextView hint;
    private LinearLayout appsRow;
    private LinearLayout actions;
    private LinearLayout clockBox;
    private LinearLayout weatherBox;
    private LinearLayout statsRow;
    private TextView appsEmpty;
    private View firstTile;
    private boolean weatherLoading;
    private long weatherAskedAt;

    private int background = Theme.DEFAULT_BACKGROUND;
    private int accent = Theme.DEFAULT_ACCENT;
    private int primaryText = 0xFFEDEEF2;
    private int secondaryText = 0xFF9AA0B0;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateClock();
            refreshWeatherNote();
            ticks.postDelayed(this, 30000);
        }
    };

    /** Fires exactly when the stored interval has elapsed, so the interval is really honoured. */
    private final Runnable weatherRefresh = new Runnable() {
        @Override
        public void run() {
            maybeLoadWeather();
        }
    };

    /** Live readings (memory, CPU, traffic) refresh while their widgets are on screen. */
    private final Runnable statsTick = new Runnable() {
        @Override
        public void run() {
            updateStats();
            ticks.postDelayed(this, 3000);
        }
    };

    /** Advances the rotating wallpaper when its interval has elapsed. */
    private final Runnable rotateTick = new Runnable() {
        @Override
        public void run() {
            advanceWallpaper();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);
        readTheme();
        buildScreen();
        applyTheme();
        loadApps();
    }

    @Override
    protected void onResume() {
        super.onResume();
        readTheme();
        applyTheme();
        updateClock();
        greeting.setText(greetingText());
        ticks.removeCallbacks(tick);
        ticks.post(tick);
        maybeResumeBlocking();
        maybeLoadWeather();
        advanceWallpaper();
        focusSomething();
    }

    /** A screen with no focused view ignores the remote, so always land on a real control. */
    private void focusSomething() {
        if (isFinishing()) {
            return;
        }
        if (firstTile != null) {
            firstTile.requestFocus();
            return;
        }
        for (int i = 0; i < actions.getChildCount(); i++) {
            View child = actions.getChildAt(i);
            if (child.isFocusable() && child.requestFocus()) {
                return;
            }
        }
    }

    @Override
    protected void onPause() {
        ticks.removeCallbacksAndMessages(null);
        super.onPause();
    }

    // ---------------------------------------------------------------- theme

    private void readTheme() {
        background = store.bgColor();
        accent = store.accentColor();
        // Over a gradient the readable text colour comes from the average of both stops.
        int textBase = Store.MODE_GRADIENT.equals(store.wallpaperMode())
                ? Theme.blend(store.gradientStart(), store.gradientEnd()) : background;
        primaryText = Theme.primaryText(textBase);
        secondaryText = Theme.secondaryText(textBase);
    }

    private void applyTheme() {
        root.setBackgroundColor(background);
        applyBackground();

        clock.setTextColor(primaryText);
        date.setTextColor(secondaryText);
        greeting.setTextColor(secondaryText);
        temperature.setTextColor(primaryText);
        condition.setTextColor(primaryText);
        city.setTextColor(secondaryText);
        weatherNote.setTextColor(secondaryText);
        appsLabel.setTextColor(accent);
        appsEmpty.setTextColor(secondaryText);
        applyWidgetVisibility();
        if (hint != null) {
            hint.setTextColor(secondaryText);
        }
        for (int i = 0; i < actions.getChildCount(); i++) {
            View child = actions.getChildAt(i);
            if (child instanceof TextView) {
                ((TextView) child).setTextColor(accent);
            }
        }
        for (int i = 0; i < appsRow.getChildCount(); i++) {
            View tile = appsRow.getChildAt(i);
            if (tile instanceof ViewGroup && ((ViewGroup) tile).getChildCount() > 1) {
                View label = ((ViewGroup) tile).getChildAt(1);
                if (label instanceof TextView) {
                    // Tiles keep their own dark card, so their label stays light on any theme.
                    ((TextView) label).setTextColor(TILE_LABEL);
                }
            }
        }
    }

    /** Paints the background for the chosen mode: flat colour, gradient, picture or rotation. */
    private void applyBackground() {
        String mode = store.wallpaperMode();
        if (Store.MODE_GRADIENT.equals(mode)) {
            wallpaper.setImageDrawable(null);
            scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{store.gradientStart(), store.gradientEnd()}));
            return;
        }
        Bitmap picture = null;
        if (Store.MODE_PICTURE.equals(mode)) {
            picture = Wallpapers.load(this);
        } else if (Store.MODE_ROTATE.equals(mode) || Store.MODE_ONLINE.equals(mode)) {
            picture = Wallpapers.loadFile(store.currentPicture());
        }
        if (picture != null) {
            wallpaper.setImageBitmap(picture);
            scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Theme.scrim(background, 0x99), Theme.scrim(background, 0x33),
                            Theme.scrim(background, 0xB3), Theme.scrim(background, 0xF2)}));
            return;
        }
        wallpaper.setImageDrawable(null);
        if (Store.MODE_COLOUR.equals(mode)) {
            scrim.setBackgroundColor(background);
            return;
        }
        // A picture mode with nothing usable yet falls back to the colour wash, not to a blank screen.
        scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{background, Theme.shade(background,
                        Theme.isLight(background) ? 0.93f : 1.35f)}));
    }

    // ---------------------------------------------------------------- widgets

    private void applyWidgetVisibility() {
        if (clockBox == null) {
            return;
        }
        clockBox.setVisibility(store.showClock() ? View.VISIBLE : View.GONE);
        weatherBox.setVisibility(store.showWeather() ? View.VISIBLE : View.GONE);
        if (store.showWeather()) {
            maybeLoadWeather();
        }
        buildStats();
    }

    /** Rebuilds the stats strip with only the readings the user enabled. */
    private void buildStats() {
        if (statsRow == null) {
            return;
        }
        statsRow.removeAllViews();
        statsRow.setVisibility(View.GONE);
        boolean any = false;
        if (store.showIp()) {
            addStat("IP address", Stats.ipAddress());
            any = true;
        }
        if (store.showMemory()) {
            addStat("Memory", Stats.memory(this));
            any = true;
        }
        if (store.showStorage()) {
            addStat("Storage", Stats.storage());
            any = true;
        }
        if (store.showCpu()) {
            addStat("CPU", Stats.cpuPercent() + "%");
            any = true;
        }
        if (store.showNetwork()) {
            addStat("Traffic since boot", Stats.networkTotals());
            any = true;
        }
        if (store.showBandwidth()) {
            addStat("Bandwidth", Stats.bandwidth());
            any = true;
        }
        statsRow.setVisibility(any ? View.VISIBLE : View.GONE);
        ticks.removeCallbacks(statsTick);
        if (any && store.liveStatsVisible()) {
            ticks.postDelayed(statsTick, 3000);
        }
    }

    private void addStat(String label, String value) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.row_bg);
        int pad = Ui.dp(this, 12);
        card.setPadding(pad, Ui.dp(this, 8), pad, Ui.dp(this, 8));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.rightMargin = Ui.dp(this, 8);
        card.setLayoutParams(params);

        TextView name = new TextView(this);
        name.setText(label.toUpperCase(Locale.US));
        name.setTextSize(9);
        name.setLetterSpacing(0.08f);
        name.setTextColor(accent);
        card.addView(name);

        TextView reading = new TextView(this);
        reading.setText(value);
        reading.setTextSize(12);
        reading.setTextColor(primaryText);
        reading.setTag(label);
        card.addView(reading);
        statsRow.addView(card);
    }

    /** Updates the readings in place so the 3 s tick never rebuilds the layout. */
    private void updateStats() {
        if (statsRow == null) {
            return;
        }
        for (int i = 0; i < statsRow.getChildCount(); i++) {
            View card = statsRow.getChildAt(i);
            if (!(card instanceof LinearLayout) || ((LinearLayout) card).getChildCount() < 2) {
                continue;
            }
            TextView value = (TextView) ((LinearLayout) card).getChildAt(1);
            Object tag = value.getTag();
            if ("IP address".equals(tag)) {
                value.setText(Stats.ipAddress());
            } else if ("Memory".equals(tag)) {
                value.setText(Stats.memory(this));
            } else if ("Storage".equals(tag)) {
                value.setText(Stats.storage());
            } else if ("CPU".equals(tag)) {
                value.setText(Stats.cpuPercent() + "%");
            } else if ("Traffic since boot".equals(tag)) {
                value.setText(Stats.networkTotals());
            } else if ("Bandwidth".equals(tag)) {
                value.setText(Stats.bandwidth());
            }
        }
    }

    // ---------------------------------------------------------------- wallpaper rotation

    /** Moves to the next picture for rotate/online modes, or schedules the next change. */
    private void advanceWallpaper() {
        String mode = store.wallpaperMode();
        boolean rotating = Store.MODE_ROTATE.equals(mode) || Store.MODE_ONLINE.equals(mode);
        if (!rotating) {
            ticks.removeCallbacks(rotateTick);
            return;
        }
        long interval = store.rotateMinutes() * 60000L;
        long age = System.currentTimeMillis() - store.currentPictureAt();
        if (store.currentPictureAt() > 0 && age < interval) {
            ticks.postDelayed(rotateTick, Math.max(10000L, interval - age));
            return;
        }
        if (Store.MODE_ONLINE.equals(mode)) {
            fetchNextOnline();
            return;
        }
        advanceFromFolder();
        ticks.postDelayed(rotateTick, interval);
    }

    private void advanceFromFolder() {
        String folder = store.rotateFolder();
        java.util.List<java.io.File> pictures = folder.length() == 0
                ? new java.util.ArrayList<java.io.File>()
                : Wallpapers.picturesIn(new java.io.File(folder));
        if (pictures.isEmpty()) {
            android.util.Log.i("DebloatTV", "wallpaper: rotation folder has no pictures (" + folder + ")");
            return;
        }
        String current = store.currentPicture();
        int index = 0;
        if ("random".equals(store.rotateOrder())) {
            index = (int) (Math.random() * pictures.size());
            if (pictures.size() > 1 && pictures.get(index).getAbsolutePath().equals(current)) {
                index = (index + 1) % pictures.size();
            }
        } else {
            for (int i = 0; i < pictures.size(); i++) {
                if (pictures.get(i).getAbsolutePath().equals(current)) {
                    index = (i + 1) % pictures.size();
                    break;
                }
            }
        }
        String path = pictures.get(index).getAbsolutePath();
        store.setCurrentPicture(path, System.currentTimeMillis());
        Bitmap picture = Wallpapers.loadFile(path);
        if (picture == null) {
            return;
        }
        wallpaper.setImageBitmap(picture);
        android.util.Log.i("DebloatTV", "wallpaper: now showing " + path);
    }

    /** Asks the wallpaper service for a fresh picture in the chosen category. */
    private void fetchNextOnline() {
        final String category = store.onlineCategory();
        WallpaperOnline.suggest(category, new WallpaperOnline.Callback() {
            @Override
            public void onSuggestions(java.util.List<WallpaperOnline.Suggestion> suggestions) {
                WallpaperOnline.Suggestion pick = null;
                for (WallpaperOnline.Suggestion suggestion : suggestions) {
                    if (suggestion.image.length() > 0) {
                        pick = suggestion;
                        break;
                    }
                }
                if (pick == null) {
                    scheduleOnlineRetry();
                    return;
                }
                final WallpaperOnline.Suggestion chosen = pick;
                final java.io.File file = WallpaperOnline.download(HomeActivity.this, chosen);
                if (file == null) {
                    scheduleOnlineRetry();
                    return;
                }
                store.setCurrentPicture(file.getAbsolutePath(), System.currentTimeMillis());
                final Bitmap picture = Wallpapers.loadFile(file.getAbsolutePath());
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (picture != null) {
                            wallpaper.setImageBitmap(picture);
                        }
                        android.util.Log.i("DebloatTV", "wallpaper: online " + chosen.category
                                + " -> " + chosen.id);
                        ticks.postDelayed(rotateTick, store.rotateMinutes() * 60000L);
                    }
                });
            }

            @Override
            public void onError(String message) {
                android.util.Log.i("DebloatTV", "wallpaper: " + message);
                scheduleOnlineRetry();
            }
        });
    }

    private void scheduleOnlineRetry() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                ticks.postDelayed(rotateTick, 5 * 60000L);
            }
        });
    }

    // ---------------------------------------------------------------- layout

    private void buildScreen() {
        root = new FrameLayout(this);
        root.setBackgroundColor(background);

        wallpaper = new ImageView(this);
        wallpaper.setScaleType(ImageView.ScaleType.CENTER_CROP);
        // Decorative only: TalkBack should read the clock and apps, not the backdrop.
        wallpaper.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(wallpaper, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        scrim = new View(this);
        scrim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(this, 56), Ui.dp(this, 40), Ui.dp(this, 56), Ui.dp(this, 36));
        root.addView(content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        content.addView(header());

        statsRow = new LinearLayout(this);
        statsRow.setOrientation(LinearLayout.HORIZONTAL);
        statsRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams statsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statsParams.topMargin = Ui.dp(this, 10);
        content.addView(statsRow, statsParams);

        content.addView(spacer(0, 1f));

        LinearLayout appsHead = new LinearLayout(this);
        appsHead.setOrientation(LinearLayout.HORIZONTAL);
        appsHead.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(appsHead);
        appsLabel = new TextView(this);
        appsLabel.setText("YOUR APPS");
        appsLabel.setTextColor(accent);
        appsLabel.setTextSize(12);
        appsLabel.setAllCaps(true);
        appsLabel.setLetterSpacing(0.12f);
        appsHead.addView(appsLabel);
        appsEmpty = new TextView(this);
        appsEmpty.setText("  ·  loading…");
        appsEmpty.setTextColor(secondaryText);
        appsEmpty.setTextSize(12);
        appsHead.addView(appsEmpty);

        HorizontalScrollView scroller = new HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setClipToPadding(false);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 118));
        scrollParams.topMargin = Ui.dp(this, 8);
        content.addView(scroller, scrollParams);

        appsRow = new LinearLayout(this);
        appsRow.setOrientation(LinearLayout.HORIZONTAL);
        appsRow.setGravity(Gravity.CENTER_VERTICAL);
        scroller.addView(appsRow, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        content.addView(spacer(Ui.dp(this, 10), 0f));

        actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(actions);
        action(actions, "Debloat", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, DebloatActivity.class));
            }
        });
        action(actions, "Speedup", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, SpeedupActivity.class));
            }
        });
        action(actions, "Restore", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, RestoreActivity.class));
            }
        });
        action(actions, "Diagnostics", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, DiagnosticsActivity.class));
            }
        });
        action(actions, "Theme", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, ThemeActivity.class));
            }
        });
        action(actions, Capabilities.homeReplacementPossible() ? "Make default Home" : "Home settings",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openHomeSettings();
                    }
                });

        hint = new TextView(this);
        hint.setText(Capabilities.homeMessage());
        hint.setTextColor(secondaryText);
        hint.setTextSize(11);
        hint.setPadding(0, Ui.dp(this, 12), 0, 0);
        content.addView(hint);

        setContentView(root);
    }

    private View header() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        clockBox = left;
        row.addView(left, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        greeting = new TextView(this);
        greeting.setTextColor(secondaryText);
        greeting.setTextSize(15);
        left.addView(greeting);

        clock = new TextView(this);
        clock.setTextColor(primaryText);
        clock.setTextSize(64);
        clock.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        clock.setIncludeFontPadding(false);
        clock.setPadding(0, Ui.dp(this, 2), 0, 0);
        left.addView(clock);

        date = new TextView(this);
        date.setTextColor(secondaryText);
        date.setTextSize(16);
        date.setPadding(0, Ui.dp(this, 4), 0, 0);
        left.addView(date);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.END);
        weatherBox = right;
        row.addView(right, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        temperature = new TextView(this);
        temperature.setTextColor(primaryText);
        temperature.setTextSize(38);
        temperature.setGravity(Gravity.END);
        temperature.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        right.addView(temperature);

        condition = new TextView(this);
        condition.setTextColor(primaryText);
        condition.setTextSize(15);
        condition.setGravity(Gravity.END);
        right.addView(condition);

        city = new TextView(this);
        city.setTextColor(secondaryText);
        city.setTextSize(13);
        city.setGravity(Gravity.END);
        right.addView(city);

        weatherNote = new TextView(this);
        weatherNote.setTextColor(secondaryText);
        weatherNote.setTextSize(11);
        weatherNote.setGravity(Gravity.END);
        right.addView(weatherNote);

        return row;
    }

    private View spacer(int height, float weight) {
        View view = new View(this);
        view.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height, weight));
        return view;
    }

    private void action(LinearLayout parent, String label, View.OnClickListener listener) {
        TextView button = new TextView(this);
        button.setText(label);
        button.setTextSize(13);
        button.setTextColor(accent);
        button.setGravity(Gravity.CENTER);
        button.setFocusable(true);
        button.setFocusableInTouchMode(true);
        button.setClickable(true);
        button.setBackgroundResource(R.drawable.row_bg);
        button.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 10));
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.rightMargin = Ui.dp(this, 10);
        parent.addView(button, params);
    }

    // ---------------------------------------------------------------- clock + name

    private void updateClock() {
        clock.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date()));
        date.setText(new SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(new Date()));
    }

    private String greetingText() {
        int hour = Integer.parseInt(new SimpleDateFormat("H", Locale.US).format(new Date()));
        String part = hour < 12 ? "Good morning" : hour < 18 ? "Good afternoon" : "Good evening";
        String name = store.name();
        return name.length() == 0 ? part : part + ", " + name;
    }

    /** A booted TV may refuse the tunnel before networking is ready; retry once we are in front. */
    private void maybeResumeBlocking() {
        if (store.blockingDesired() && !TelemetryVpn.isActive(this)) {
            TelemetryVpn.start(this);
            android.util.Log.i("DebloatTV", "home: blocking was on, asking the sinkhole to start");
        }
    }

    // ---------------------------------------------------------------- weather

    private void maybeLoadWeather() {
        String cache = store.weatherText();
        showCachedWeather(cache);
        refreshWeatherNote();

        long now = System.currentTimeMillis();
        long interval = store.weatherIntervalMinutes() * 60000L;
        long age = cacheAge(cache, now);

        if (weatherLoading) {
            scheduleWeatherRefresh(30000L);
            return;
        }
        if (age < interval) {
            scheduleWeatherRefresh(Math.max(10000L, interval - age));
            return;
        }
        if (now - weatherAskedAt < 60000L) {
            scheduleWeatherRefresh(30000L);
            return;
        }

        weatherAskedAt = now;
        weatherLoading = true;
        weatherNote.setText("updating…");
        android.util.Log.i("DebloatTV", "weather: refreshing, every "
                + store.weatherIntervalMinutes() + " min");
        Weather.load(new Weather.Callback() {
            @Override
            public void onWeather(final Weather.Result result) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        weatherLoading = false;
                        temperature.setText(Math.round(result.temperature) + "°");
                        condition.setText(result.condition);
                        city.setText(result.city.length() == 0 ? "nearby" : result.city);
                        weatherNote.setText("now · IP location");
                        store.setWeatherText(result.city + "\t" + Math.round(result.temperature)
                                + "\t" + result.condition + "\t" + System.currentTimeMillis());
                        refreshWeatherNote();
                        scheduleWeatherRefresh(store.weatherIntervalMinutes() * 60000L);
                    }
                });
            }

            @Override
            public void onError(final String message) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        weatherLoading = false;
                        weatherNote.setText("weather offline");
                        if (city.getText().length() == 0) {
                            city.setText("no location");
                        }
                        android.util.Log.i("DebloatTV", "weather: " + message);
                        refreshWeatherNote();
                        scheduleWeatherRefresh(60000L);
                    }
                });
            }
        });
    }

    private void scheduleWeatherRefresh(long delayMs) {
        ticks.removeCallbacks(weatherRefresh);
        if (delayMs > 0) {
            ticks.postDelayed(weatherRefresh, delayMs);
        }
    }

    /** Keeps the note honest as the reading ages: "12 min ago · every 30 min". */
    private void refreshWeatherNote() {
        if (weatherLoading) {
            return;
        }
        String[] parts = store.weatherText().split("\t");
        if (parts.length < 4) {
            weatherNote.setText("every " + store.weatherIntervalMinutes() + " min");
            return;
        }
        long age = cacheAge(store.weatherText(), System.currentTimeMillis());
        weatherNote.setText(ageText(age) + "  ·  every " + store.weatherIntervalMinutes() + " min");
    }

    /** Paints the stored reading, or the placeholder when there is nothing usable yet. */
    private void showCachedWeather(String cache) {
        String[] parts = cache.split("\t");
        if (parts.length < 4) {
            temperature.setText("--°");
            condition.setText("Weather");
            city.setText("locating…");
            return;
        }
        temperature.setText(parts[1] + "°");
        condition.setText(parts[2]);
        city.setText(parts[0]);
        long age = cacheAge(cache, System.currentTimeMillis());
        weatherNote.setText(age == Long.MAX_VALUE ? "IP location" : ageText(age));
    }

    /** Milliseconds since the reading was stored; {@link Long#MAX_VALUE} when there is none. */
    private static long cacheAge(String cache, long now) {
        String[] parts = cache.split("\t");
        if (parts.length < 4) {
            return Long.MAX_VALUE;
        }
        try {
            return now - Long.parseLong(parts[3]);
        } catch (NumberFormatException ignored) {
            return Long.MAX_VALUE;
        }
    }

    private String ageText(long age) {
        long minutes = age / 60000L;
        if (minutes < 2) {
            return "just now · IP location";
        }
        if (minutes < 60) {
            return minutes + " min ago · IP location";
        }
        return (minutes / 60) + " h ago · IP location";
    }

    // ---------------------------------------------------------------- apps

    private void loadApps() {
        final PackageManager pm = getPackageManager();
        Map<String, ResolveInfo> byPackage = new LinkedHashMap<String, ResolveInfo>();

        Intent leanback = new Intent(Intent.ACTION_MAIN);
        leanback.addCategory("android.intent.category.LEANBACK_LAUNCHER");
        for (ResolveInfo info : pm.queryIntentActivities(leanback, 0)) {
            add(byPackage, info);
        }

        Intent normal = new Intent(Intent.ACTION_MAIN);
        normal.addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo info : pm.queryIntentActivities(normal, 0)) {
            add(byPackage, info);
        }

        List<ResolveInfo> apps = new ArrayList<ResolveInfo>(byPackage.values());
        Collections.sort(apps, new Comparator<ResolveInfo>() {
            @Override
            public int compare(ResolveInfo a, ResolveInfo b) {
                String left = String.valueOf(a.loadLabel(pm)).toLowerCase(Locale.US);
                String right = String.valueOf(b.loadLabel(pm)).toLowerCase(Locale.US);
                return left.compareTo(right);
            }
        });

        appsRow.removeAllViews();
        firstTile = null;
        int shown = 0;
        for (ResolveInfo info : apps) {
            if (shown >= MAX_APPS) {
                break;
            }
            View tile = tile(pm, info);
            if (tile == null) {
                continue;
            }
            appsRow.addView(tile);
            if (firstTile == null) {
                firstTile = tile;
            }
            shown++;
        }

        if (shown == 0) {
            appsEmpty.setText("  ·  no launchable apps found");
            focusSomething();
        } else {
            appsEmpty.setText("  ·  " + shown + " found");
            if (firstTile != null) {
                firstTile.requestFocus();
            }
        }
    }

    private void add(Map<String, ResolveInfo> map, ResolveInfo info) {
        if (info.activityInfo == null) {
            return;
        }
        String pkg = info.activityInfo.packageName;
        if (SELF.equals(pkg) || map.containsKey(pkg)) {
            return;
        }
        map.put(pkg, info);
    }

    private View tile(final PackageManager pm, final ResolveInfo info) {
        final String pkg = info.activityInfo.packageName;
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setFocusable(true);
        tile.setFocusableInTouchMode(true);
        tile.setClickable(true);
        tile.setBackgroundResource(R.drawable.row_bg);
        tile.setPadding(Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 8));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                Ui.dp(this, 108), Ui.dp(this, 104));
        params.rightMargin = Ui.dp(this, 8);
        tile.setLayoutParams(params);

        ImageView icon = new ImageView(this);
        try {
            icon.setImageDrawable(info.loadIcon(pm));
        } catch (Throwable ignored) {
        }
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
                Ui.dp(this, 44), Ui.dp(this, 44));
        tile.addView(icon, iconParams);

        TextView label = new TextView(this);
        label.setText(String.valueOf(info.loadLabel(pm)));
        label.setTextColor(TILE_LABEL);
        label.setTextSize(10);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(1);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                Ui.dp(this, 92), ViewGroup.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = Ui.dp(this, 6);
        tile.addView(label, labelParams);

        tile.setContentDescription("Open " + String.valueOf(info.loadLabel(pm)));
        tile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent launch = pm.getLaunchIntentForPackage(pkg);
                if (launch == null) {
                    Toast.makeText(HomeActivity.this, "This app has no launcher entry",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                try {
                    startActivity(launch);
                } catch (Throwable problem) {
                    Toast.makeText(HomeActivity.this, "Could not open " + pkg,
                            Toast.LENGTH_SHORT).show();
                }
            }
        });
        return tile;
    }

    // ---------------------------------------------------------------- system home

    private void openHomeSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
            return;
        } catch (Throwable ignored) {
        }
        try {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        } catch (Throwable problem) {
            Toast.makeText(this, "This firmware has no home settings screen",
                    Toast.LENGTH_LONG).show();
        }
    }
}
