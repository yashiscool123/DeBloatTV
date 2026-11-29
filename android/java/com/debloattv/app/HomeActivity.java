package com.debloattv.app;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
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
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The DeBloatTV launcher: a hybrid of the Amazon Fire TV launcher and the Apple TV one.
 *
 * <p>From Amazon it takes the left navigation rail (Home / Apps / Tools) and the app shelf. From
 * Apple TV it takes the focus-driven hero — whatever tile you land on fills the banner with its icon
 * and its own colour wash — plus the large clock and very little chrome.</p>
 *
 * <p>It registers for {@code CATEGORY_HOME}, so Android TV and Google TV offer it as a system
 * launcher; Fire OS keeps Amazon's launcher whatever a third-party app declares. The hint line says
 * which of the two is happening instead of pretending.</p>
 */
public class HomeActivity extends Activity {

    private static final String SELF = "com.debloattv.app";
    private static final int MAX_APPS = 200;
    private static final int GRID_COLUMNS = 6;
    private static final int TILE_LABEL = 0xFFEDEEF2;

    private static final int SECTION_HOME = 0;
    private static final int SECTION_APPS = 1;
    private static final int SECTION_TOOLS = 2;

    private final Handler ticks = new Handler();
    private Store store;
    private PackageManager pm;

    private FrameLayout root;
    private View scrim;
    private ImageView wallpaper;

    private LinearLayout clockBox;
    private TextView clock;
    private TextView date;
    private TextView greeting;
    private TextView weatherLine;
    private TextView blockLine;

    private FrameLayout hero;
    private ImageView heroIcon;
    private TextView heroTitle;
    private TextView heroSub;
    private TextView heroTag;
    private TextView shelfLabel;
    private LinearLayout statsRow;

    private LinearLayout homeBody;
    private ScrollView appsScroller;
    private LinearLayout appsGrid;
    private LinearLayout toolsBody;
    private HorizontalScrollView shelfScroller;
    private LinearLayout appsRow;
    private TextView appsEmpty;
    private TextView hint;

    private final List<TextView> navItems = new ArrayList<TextView>();
    private final List<View> toolButtons = new ArrayList<View>();
    /** One view per app. The shelf and the grid move these, they are never built twice. */
    private final List<View> tiles = new ArrayList<View>();
    /** Icons, labels and hero tints are read once per package, not once per focus move. */
    private final Map<String, Drawable> iconCache = new HashMap<String, Drawable>();
    private final Map<String, Integer> tintCache = new HashMap<String, Integer>();
    private final Map<String, String> labelCache = new HashMap<String, String>();
    private boolean tilesPlaced;
    private boolean tilesInGrid;
    private int section = SECTION_HOME;
    private View firstTile;
    private int appCount;

    private boolean weatherLoading;
    private long weatherAskedAt;

    private int background = Theme.DEFAULT_BACKGROUND;
    private int accent = Theme.DEFAULT_ACCENT;
    private int primaryText = 0xFFEDEEF2;
    private int secondaryText = 0xFF9AA0B0;
    private int heroBase = Theme.DEFAULT_BACKGROUND;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateClock();
            refreshWeatherNote();
            updateBlockLine();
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
        pm = getPackageManager();
        readTheme();
        buildScreen();
        applyTheme();
        loadApps();
        updateBlockLine();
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
        showSection(section);
        focusSomething();
    }

    /** A screen with no focused view ignores the remote, so always land on a real control. */
    private void focusSomething() {
        if (isFinishing()) {
            return;
        }
        if (section != SECTION_TOOLS && firstTile != null && firstTile.requestFocus()) {
            return;
        }
        // The visible section must own the focus: leaving it on the Home rail while Tools is painted
        // makes the first OK press look like it did nothing.
        if (section == SECTION_TOOLS && !toolButtons.isEmpty()
                && toolButtons.get(0).requestFocus()) {
            return;
        }
        for (TextView item : navItems) {
            if (item.requestFocus()) {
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
        heroBase = Store.MODE_GRADIENT.equals(store.wallpaperMode())
                ? Gradient.blend(store.gradientStops()) : background;
        primaryText = Theme.primaryText(heroBase);
        secondaryText = Theme.secondaryText(heroBase);
    }

    private void applyTheme() {
        root.setBackgroundColor(background);
        applyBackground();

        brand().setTextColor(accent);
        for (TextView item : navItems) {
            item.setTextColor(accent);
        }
        clock.setTextColor(primaryText);
        date.setTextColor(secondaryText);
        greeting.setTextColor(secondaryText);
        weatherLine.setTextColor(secondaryText);
        blockLine.setTextColor(secondaryText);
        appsEmpty.setTextColor(secondaryText);
        shelfLabel.setTextColor(accent);
        if (hint != null) {
            hint.setTextColor(secondaryText);
        }
        applyWidgetVisibility();
    }

    private TextView brandView;

    private TextView brand() {
        return brandView;
    }

    /** Paints the background for the chosen mode: flat colour, gradient, picture or rotation. */
    private void applyBackground() {
        String mode = store.wallpaperMode();
        if (Store.MODE_GRADIENT.equals(mode)) {
            wallpaper.setImageDrawable(null);
            scrim.setBackground(new GradientBackdrop(store.gradientStops(),
                    store.gradientAngle()));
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
        List<Gradient.Stop> wash = new ArrayList<Gradient.Stop>();
        wash.add(new Gradient.Stop(background, 0));
        wash.add(new Gradient.Stop(Theme.shade(background,
                Theme.isLight(background) ? 0.93f : 1.35f), 100));
        scrim.setBackground(new GradientBackdrop(wash, store.gradientAngle()));
    }

    // ---------------------------------------------------------------- widgets

    private void applyWidgetVisibility() {
        if (clockBox == null) {
            return;
        }
        clockBox.setVisibility(store.showClock() ? View.VISIBLE : View.GONE);
        weatherLine.setVisibility(store.showWeather() ? View.VISIBLE : View.GONE);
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
        int pad = Ui.dp(this, 10);
        card.setPadding(pad, Ui.dp(this, 6), pad, Ui.dp(this, 6));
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
        List<java.io.File> pictures = folder.length() == 0
                ? new ArrayList<java.io.File>()
                : Wallpapers.picturesIn(new java.io.File(folder));
        if (pictures.isEmpty()) {
            android.util.Log.i("DebloatTV", "wallpaper: rotation folder has no pictures ("
                    + folder + ")");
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
            public void onSuggestions(List<WallpaperOnline.Suggestion> suggestions) {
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

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(body, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        body.addView(rail(), new LinearLayout.LayoutParams(Ui.dp(this, 236),
                ViewGroup.LayoutParams.MATCH_PARENT));
        body.addView(contentArea(), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        setContentView(root);
    }

    /** The Amazon-style left rail: brand, section list, then the clock and status. */
    private View rail() {
        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setPadding(Ui.dp(this, 24), Ui.dp(this, 28), Ui.dp(this, 16), Ui.dp(this, 24));

        brandView = new TextView(this);
        brandView.setText("DebloatTV");
        brandView.setTextColor(accent);
        brandView.setTextSize(15);
        brandView.setAllCaps(true);
        brandView.setLetterSpacing(0.18f);
        rail.addView(brandView);

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams navParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        navParams.topMargin = Ui.dp(this, 22);
        rail.addView(nav, navParams);
        addNav(nav, "Home", SECTION_HOME);
        addNav(nav, "Apps", SECTION_APPS);
        addNav(nav, "Tools", SECTION_TOOLS);

        View spacer = new View(this);
        rail.addView(spacer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        clockBox = new LinearLayout(this);
        clockBox.setOrientation(LinearLayout.VERTICAL);
        rail.addView(clockBox);

        greeting = new TextView(this);
        greeting.setTextColor(secondaryText);
        greeting.setTextSize(12);
        clockBox.addView(greeting);

        clock = new TextView(this);
        clock.setTextColor(primaryText);
        clock.setTextSize(42);
        clock.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        clock.setIncludeFontPadding(false);
        clock.setPadding(0, Ui.dp(this, 2), 0, 0);
        clockBox.addView(clock);

        date = new TextView(this);
        date.setTextColor(secondaryText);
        date.setTextSize(12);
        date.setPadding(0, Ui.dp(this, 2), 0, 0);
        clockBox.addView(date);

        weatherLine = new TextView(this);
        weatherLine.setTextColor(secondaryText);
        weatherLine.setTextSize(12);
        weatherLine.setPadding(0, Ui.dp(this, 10), 0, 0);
        weatherLine.setText("Weather");
        rail.addView(weatherLine);

        blockLine = new TextView(this);
        blockLine.setTextColor(secondaryText);
        blockLine.setTextSize(11);
        blockLine.setPadding(0, Ui.dp(this, 6), 0, 0);
        blockLine.setText("Sinkhole off");
        rail.addView(blockLine);

        return rail;
    }

    private void addNav(LinearLayout parent, String label, final int value) {
        final TextView item = new TextView(this);
        item.setText(label);
        item.setTextSize(14);
        item.setTextColor(accent);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setFocusable(true);
        item.setFocusableInTouchMode(true);
        item.setClickable(true);
        item.setBackgroundResource(R.drawable.row_bg);
        item.setPadding(Ui.dp(this, 16), Ui.dp(this, 11), Ui.dp(this, 16), Ui.dp(this, 11));
        item.setContentDescription(label + " section");
        item.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSection(value);
            }
        });
        // Deliberately not switched on focus: browsing the rail must not change the page under the
        // user, which used to leave the heading and the shelf disagreeing.
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = Ui.dp(this, 6);
        parent.addView(item, params);
        navItems.add(item);
    }

    private View contentArea() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(this, 8), Ui.dp(this, 30), Ui.dp(this, 48), Ui.dp(this, 24));

        content.addView(heroBanner());

        statsRow = new LinearLayout(this);
        statsRow.setOrientation(LinearLayout.HORIZONTAL);
        statsRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams statsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statsParams.topMargin = Ui.dp(this, 10);
        content.addView(statsRow, statsParams);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headParams.topMargin = Ui.dp(this, 18);
        content.addView(head, headParams);

        shelfLabel = new TextView(this);
        shelfLabel.setText("Your apps");
        shelfLabel.setTextColor(accent);
        shelfLabel.setTextSize(12);
        shelfLabel.setAllCaps(true);
        shelfLabel.setLetterSpacing(0.14f);
        head.addView(shelfLabel);

        appsEmpty = new TextView(this);
        appsEmpty.setText("  ·  loading…");
        appsEmpty.setTextColor(secondaryText);
        appsEmpty.setTextSize(12);
        head.addView(appsEmpty);

        FrameLayout bodies = new FrameLayout(this);
        content.addView(bodies, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        homeBody = new LinearLayout(this);
        homeBody.setOrientation(LinearLayout.VERTICAL);
        bodies.addView(homeBody, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        shelfScroller = new HorizontalScrollView(this);
        shelfScroller.setHorizontalScrollBarEnabled(false);
        shelfScroller.setClipToPadding(false);
        LinearLayout.LayoutParams shelfParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 128));
        shelfParams.topMargin = Ui.dp(this, 10);
        homeBody.addView(shelfScroller, shelfParams);

        appsRow = new LinearLayout(this);
        appsRow.setOrientation(LinearLayout.HORIZONTAL);
        appsRow.setGravity(Gravity.CENTER_VERTICAL);
        shelfScroller.addView(appsRow, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        appsScroller = new ScrollView(this);
        appsScroller.setVerticalScrollBarEnabled(false);
        appsScroller.setVisibility(View.GONE);
        bodies.addView(appsScroller, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        appsGrid = new LinearLayout(this);
        appsGrid.setOrientation(LinearLayout.VERTICAL);
        appsGrid.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        appsScroller.addView(appsGrid);

        toolsBody = new LinearLayout(this);
        toolsBody.setOrientation(LinearLayout.VERTICAL);
        toolsBody.setVisibility(View.GONE);
        bodies.addView(toolsBody, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        buildTools(toolsBody);

        hint = new TextView(this);
        hint.setText(Capabilities.homeMessage());
        hint.setTextColor(secondaryText);
        hint.setTextSize(11);
        hint.setPadding(0, Ui.dp(this, 12), 0, 0);
        content.addView(hint);

        return content;
    }

    /** The Apple TV part: a wide banner that follows whatever tile currently has focus. */
    private View heroBanner() {
        hero = new FrameLayout(this);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 248));
        hero.setLayoutParams(params);
        hero.setPadding(Ui.dp(this, 28), Ui.dp(this, 24), Ui.dp(this, 28), Ui.dp(this, 24));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        hero.addView(row, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        heroIcon = new ImageView(this);
        heroIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        row.addView(heroIcon, new LinearLayout.LayoutParams(Ui.dp(this, 132),
                Ui.dp(this, 132)));

        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(Ui.dp(this, 26), 0, 0, 0);
        row.addView(words, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        heroTitle = new TextView(this);
        heroTitle.setTextColor(primaryText);
        heroTitle.setTextSize(34);
        heroTitle.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        words.addView(heroTitle);

        heroSub = new TextView(this);
        heroSub.setTextColor(secondaryText);
        heroSub.setTextSize(13);
        heroSub.setPadding(0, Ui.dp(this, 4), 0, 0);
        words.addView(heroSub);

        heroTag = new TextView(this);
        heroTag.setTextColor(accent);
        heroTag.setTextSize(11);
        heroTag.setAllCaps(true);
        heroTag.setLetterSpacing(0.12f);
        heroTag.setPadding(0, Ui.dp(this, 12), 0, 0);
        words.addView(heroTag);

        showDefaultHero();
        return hero;
    }

    private void showDefaultHero() {
        if (heroTitle == null) {
            return;
        }
        try {
            heroIcon.setImageDrawable(getPackageManager().getApplicationIcon(getPackageName()));
        } catch (Throwable ignored) {
        }
        heroTitle.setText("DebloatTV");
        heroSub.setText("Debloat, de-telemetry and speed up this TV");
        heroTag.setText("Left rail · pick a section");
        paintHero(accent);
    }

    /** Washes the banner in the focused app's own colour, the way the Apple TV top shelf does. */
    private void paintHero(int colour) {
        List<Gradient.Stop> wash = new ArrayList<Gradient.Stop>();
        wash.add(new Gradient.Stop((colour & 0x00FFFFFF) | 0x73000000, 0));
        wash.add(new Gradient.Stop((colour & 0x00FFFFFF) | 0x1F000000, 55));
        wash.add(new Gradient.Stop((background & 0x00FFFFFF) | 0x59000000, 100));
        hero.setBackground(new GradientBackdrop(wash, 0, Ui.dp(this, 18)));
    }

    private void showHero(final ResolveInfo info) {
        if (heroTitle == null || info == null) {
            return;
        }
        heroTitle.setText(label(info));
        heroSub.setText(info.activityInfo.packageName);
        heroTag.setText("Press OK to open");
        heroIcon.setImageDrawable(icon(info));
        paintHero(tint(info));
    }

    /** The app's icon, loaded from the package manager once per package. */
    private Drawable icon(ResolveInfo info) {
        String pkg = info.activityInfo.packageName;
        Drawable cached = iconCache.get(pkg);
        if (cached != null) {
            return cached;
        }
        Drawable loaded = null;
        try {
            loaded = info.loadIcon(pm);
        } catch (Throwable ignored) {
        }
        if (loaded != null) {
            iconCache.put(pkg, loaded);
        }
        return loaded;
    }

    private String label(ResolveInfo info) {
        String pkg = info.activityInfo.packageName;
        String cached = labelCache.get(pkg);
        if (cached != null) {
            return cached;
        }
        String loaded = String.valueOf(info.loadLabel(pm));
        labelCache.put(pkg, loaded);
        return loaded;
    }

    /** The banner tint, averaged once per app instead of on every focus move. */
    private int tint(ResolveInfo info) {
        String pkg = info.activityInfo.packageName;
        Integer cached = tintCache.get(pkg);
        if (cached != null) {
            return cached;
        }
        int colour = accent;
        Drawable drawable = icon(info);
        if (drawable != null) {
            try {
                colour = dominantColour(drawable);
            } catch (Throwable ignored) {
            }
        }
        tintCache.put(pkg, colour);
        return colour;
    }

    /** A rough average of the icon's visible pixels, used only as the banner's tint. */
    private int dominantColour(android.graphics.drawable.Drawable icon) {
        Bitmap bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
        icon.setBounds(0, 0, 24, 24);
        icon.draw(canvas);
        long red = 0;
        long green = 0;
        long blue = 0;
        int counted = 0;
        for (int y = 0; y < 24; y++) {
            for (int x = 0; x < 24; x++) {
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
        bitmap.recycle();
        if (counted == 0) {
            return accent;
        }
        int colour = 0xFF000000 | ((int) (red / counted) << 16)
                | ((int) (green / counted) << 8) | (int) (blue / counted);
        // Very dark icon backgrounds make a useless wash; fall back to the accent.
        return Gradient.luminance(colour) < 40 ? accent : colour;
    }

    private void buildTools(LinearLayout parent) {
        toolButtons.clear();
        Ui.text(this, parent, "The same controls as the DebloatTV app, one press away.",
                secondaryText, 12);
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, Ui.dp(this, 16), 0, 0);
        parent.addView(row1);
        action(row1, "Debloat & telemetry", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, DebloatActivity.class));
            }
        });
        action(row1, "Speedup & storage", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, SpeedupActivity.class));
            }
        });
        action(row1, "Bloat & memory", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, SuggestionsActivity.class));
            }
        });

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, Ui.dp(this, 10), 0, 0);
        parent.addView(row2);
        action(row2, "Restore", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, RestoreActivity.class));
            }
        });
        action(row2, "Diagnostics", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, DiagnosticsActivity.class));
            }
        });
        action(row2, "Theme & weather", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, ThemeActivity.class));
            }
        });
        action(row2, Capabilities.homeReplacementPossible() ? "Make default Home" : "Home settings",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openHomeSettings();
                    }
                });
    }

    private void action(LinearLayout parent, String label, View.OnClickListener listener) {
        TextView button = new TextView(this);
        toolButtons.add(button);
        button.setText(label);
        button.setTextSize(13);
        button.setTextColor(accent);
        button.setGravity(Gravity.CENTER);
        button.setFocusable(true);
        button.setFocusableInTouchMode(true);
        button.setClickable(true);
        button.setBackgroundResource(R.drawable.row_bg);
        button.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 12));
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.rightMargin = Ui.dp(this, 10);
        parent.addView(button, params);
    }

    // ---------------------------------------------------------------- sections

    private void showSection(int value) {
        section = value;
        homeBody.setVisibility(value == SECTION_HOME ? View.VISIBLE : View.GONE);
        appsScroller.setVisibility(value == SECTION_APPS ? View.VISIBLE : View.GONE);
        toolsBody.setVisibility(value == SECTION_TOOLS ? View.VISIBLE : View.GONE);
        shelfLabel.setText(value == SECTION_APPS ? "All apps"
                : value == SECTION_TOOLS ? "Tools" : "Your apps");
        for (int i = 0; i < navItems.size(); i++) {
            navItems.get(i).setSelected(i == value);
        }
        placeTiles(value == SECTION_APPS);
        if (value == SECTION_TOOLS) {
            showDefaultHero();
        } else if (firstTile != null) {
            firstTile.requestFocus();
        }
    }

    /**
     * Puts the one set of app tiles into the shelf or into the 6-per-row grid.
     *
     * <p>Building a second tile per app doubled both the view count and the icon decoding on an
     * 895 MB stick. Moving the existing views is cheap and keeps focusable identity stable.</p>
     */
    private void placeTiles(boolean grid) {
        if (tilesPlaced && tilesInGrid == grid) {
            return;
        }
        appsRow.removeAllViews();
        appsGrid.removeAllViews();
        if (grid) {
            LinearLayout row = null;
            for (int i = 0; i < tiles.size(); i++) {
                if (i % GRID_COLUMNS == 0) {
                    row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
                    appsGrid.addView(row);
                }
                row.addView(tiles.get(i));
            }
        } else {
            for (View tile : tiles) {
                appsRow.addView(tile);
            }
        }
        tilesInGrid = grid;
        tilesPlaced = true;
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

    /** Reads the sinkhole's real state, so the rail never claims a tunnel that is not there. */
    private void updateBlockLine() {
        if (blockLine == null) {
            return;
        }
        if (!store.blockingDesired()) {
            blockLine.setText("Sinkhole off");
            return;
        }
        blockLine.setText(TelemetryVpn.isActive(this) ? "Sinkhole active · 120 domains"
                : "Sinkhole starting…");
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
        if (!store.showWeather()) {
            return;
        }
        String cache = store.weatherText();
        showCachedWeather(cache);

        long now = System.currentTimeMillis();
        long interval = store.weatherIntervalMinutes() * 60000L;
        long age = cacheAge(cache, now);

        if (weatherLoading) {
            scheduleWeatherRefresh(30000L);
            return;
        }
        if (age < interval) {
            refreshWeatherNote();
            scheduleWeatherRefresh(Math.max(10000L, interval - age));
            return;
        }
        if (now - weatherAskedAt < 60000L) {
            scheduleWeatherRefresh(30000L);
            return;
        }

        weatherAskedAt = now;
        weatherLoading = true;
        weatherLine.setText("Weather · updating…");
        android.util.Log.i("DebloatTV", "weather: refreshing, every "
                + store.weatherIntervalMinutes() + " min");
        Weather.load(new Weather.Callback() {
            @Override
            public void onWeather(final Weather.Result result) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        weatherLoading = false;
                        weatherLine.setText(Math.round(result.temperature) + "°  ·  "
                                + result.condition + "  ·  "
                                + (result.city.length() == 0 ? "nearby" : result.city));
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
                        weatherLine.setText("Weather offline");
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
        if (weatherLoading || weatherLine == null) {
            return;
        }
        String cache = store.weatherText();
        String[] parts = cache.split("\t");
        String every = "every " + store.weatherIntervalMinutes() + " min";
        if (parts.length < 4) {
            weatherLine.setText("Weather  ·  " + every);
            return;
        }
        long age = cacheAge(cache, System.currentTimeMillis());
        weatherLine.setText(parts[1] + "°  ·  " + parts[2] + "  ·  " + ageText(age)
                + "  ·  " + every);
    }

    /** Paints the stored reading, or the placeholder when there is nothing usable yet. */
    private void showCachedWeather(String cache) {
        String[] parts = cache.split("\t");
        if (parts.length < 4) {
            weatherLine.setText("Weather  ·  locating…");
            return;
        }
        weatherLine.setText(parts[1] + "°  ·  " + parts[2] + "  ·  " + parts[0]);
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
            return "now";
        }
        if (minutes < 60) {
            return minutes + " min ago";
        }
        return (minutes / 60) + " h ago";
    }

    // ---------------------------------------------------------------- apps

    private void loadApps() {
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

        tiles.clear();
        iconCache.clear();
        tintCache.clear();
        labelCache.clear();
        firstTile = null;
        int shown = 0;
        for (ResolveInfo info : apps) {
            if (shown >= MAX_APPS) {
                break;
            }
            tiles.add(tile(info));
            shown++;
        }
        firstTile = tiles.isEmpty() ? null : tiles.get(0);
        tilesPlaced = false;
        placeTiles(section == SECTION_APPS);

        appCount = shown;
        if (shown == 0) {
            appsEmpty.setText("  ·  no launchable apps found");
            showDefaultHero();
            focusSomething();
        } else {
            appsEmpty.setText("  ·  " + shown + " found");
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

    private View tile(final ResolveInfo info) {
        final String pkg = info.activityInfo.packageName;
        final String name = label(info);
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

        ImageView iconView = new ImageView(this);
        iconView.setImageDrawable(icon(info));
        tile.addView(iconView, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));

        TextView label = new TextView(this);
        label.setText(name);
        label.setTextColor(TILE_LABEL);
        label.setTextSize(10);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(1);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                Ui.dp(this, 92), ViewGroup.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = Ui.dp(this, 6);
        tile.addView(label, labelParams);

        tile.setContentDescription("Open " + name);
        tile.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus) {
                    showHero(info);
                }
            }
        });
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
