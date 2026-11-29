package com.debloattv.app;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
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
    /** Five tiles of 112 dp still fit the content column at 1080p, six did not. */
    private static final int GRID_COLUMNS = 5;
    /** At most three stat cards per line, so six of them wrap instead of running off screen. */
    private static final int STATS_PER_LINE = 3;
    /** App icons are drawn once into this square, instead of keeping each APK's full-size icon. */
    private static final int ICON_PX = 96;

    private static final int SECTION_HOME = 0;
    private static final int SECTION_APPS = 1;
    private static final int SECTION_TOOLS = 2;
    /** The firmware's own settings screens, the Home-app picker and the boot controls. */
    private static final int SECTION_SYSTEM = 3;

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
    private LinearLayout statsLine;
    private int statsInLine;

    private LinearLayout homeBody;
    private ScrollView appsScroller;
    private LinearLayout appsGrid;
    private ScrollView toolsScroller;
    private LinearLayout toolsBody;
    private ScrollView systemScroller;
    private LinearLayout systemBody;
    private HorizontalScrollView shelfScroller;
    private LinearLayout appsRow;
    private TextView appsEmpty;
    private TextView hint;

    private final List<TextView> navItems = new ArrayList<TextView>();
    private final List<View> toolButtons = new ArrayList<View>();
    private final List<View> systemButtons = new ArrayList<View>();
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
    /** The colour text actually sits on after the wallpaper scrim; all contrast maths uses it. */
    private int surface = Theme.DEFAULT_BACKGROUND;
    private int primaryText;
    private int secondaryText;
    /** The accent pushed until it clears AA on this surface, instead of trusting it to be bright. */
    private int accentText = Theme.DEFAULT_ACCENT;
    /** The accent measured against the glass fill, for text that sits on a panel. */
    private int accentGlass = Theme.DEFAULT_ACCENT;
    /** Text over a glass panel, which is a slightly lighter/darker surface than the page. */
    private int onGlass = 0xFFF5F6FA;
    private Drawable glass;
    private String glassStyle = ThemeProfile.GLASS_AUTO;
    private View railView;
    private int heroTint = Theme.DEFAULT_ACCENT;

    /** One decoded wallpaper at a time, freed as soon as the picture changes or the screen goes. */
    private Bitmap wallpaperBitmap;
    private String wallpaperKey = "";
    private final List<Bitmap> iconBitmaps = new ArrayList<Bitmap>();
    /** Only rebuild the stats strip when the chosen widgets change; onResume runs this often. */
    private String statsSignature;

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
        styleTiles();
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
        if (section == SECTION_SYSTEM && !systemButtons.isEmpty()
                && systemButtons.get(0).requestFocus()) {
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

    @Override
    protected void onDestroy() {
        ticks.removeCallbacksAndMessages(null);
        releaseWallpaper();
        if (heroIcon != null) {
            heroIcon.setImageDrawable(null);
        }
        for (Bitmap bitmap : iconBitmaps) {
            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
        }
        iconBitmaps.clear();
        iconCache.clear();
        tintCache.clear();
        labelCache.clear();
        tiles.clear();
        super.onDestroy();
    }

    // ---------------------------------------------------------------- theme

    private void readTheme() {
        background = store.bgColor();
        accent = store.accentColor();
    }

    /**
     * Repaints everything for the current background.
     *
     * <p>Order matters: the surface is decided first (the wallpaper's own tone, harmonised with the
     * theme), then every text colour is measured against it, then the background and the glass
     * panels are drawn. That is what guarantees a readable clock on a white wallpaper and a visible
     * accent on a bright one.</p>
     */
    private void applyTheme() {
        root.setBackgroundColor(background);
        glassStyle = store.glassStyle();
        // A wallpaper with the colour layer switched off always gets the transparent glass finish,
        // whatever glass style was stored: the picture is the background, panels are frosted glass.
        if (!store.wallpaperScrim() && pictureMode()) {
            glassStyle = ThemeProfile.GLASS_AUTO;
        }
        surface = computeSurface();
        primaryText = Theme.textOn(surface);
        secondaryText = Theme.mutedOn(surface);
        accentText = Theme.ensureContrast(accent, surface, 4.5);
        onGlass = Glass.onGlass(surface, glassStyle);
        accentGlass = Theme.ensureContrast(accent,
                Theme.composite(surface, Glass.tint(surface, glassStyle)), 4.5);
        glass = Glass.panel(accentText, surface, Ui.dp(this, 16), getResources(), glassStyle);
        applyBackground();

        if (railView != null) {
            railView.setBackground(Glass.rail(surface, glassStyle));
        }
        brand().setTextColor(accentText);
        for (TextView item : navItems) {
            item.setTextColor(accentGlass);
            applyGlass(item);
        }
        for (View button : toolButtons) {
            if (button instanceof TextView) {
                ((TextView) button).setTextColor(accentGlass);
            }
            applyGlass(button);
        }
        clock.setTextColor(primaryText);
        date.setTextColor(secondaryText);
        greeting.setTextColor(secondaryText);
        weatherLine.setTextColor(secondaryText);
        blockLine.setTextColor(secondaryText);
        appsEmpty.setTextColor(secondaryText);
        shelfLabel.setTextColor(accentText);
        if (hint != null) {
            hint.setTextColor(secondaryText);
        }
        styleTiles();
        applyWidgetVisibility();
        styleStats();
        paintHero(heroTint);
    }

    /** Paints the glass backgrounds and label colour on the one set of app tiles. */
    private void styleTiles() {
        for (View tile : tiles) {
            applyGlass(tile);
            if (!(tile instanceof LinearLayout)) {
                continue;
            }
            View label = ((LinearLayout) tile).getChildAt(1);
            if (label instanceof TextView) {
                ((TextView) label).setTextColor(onGlass);
            }
        }
    }

    /** A state list keeps its own bounds, so every view gets its own tiny copy. */
    private void applyGlass(View view) {
        if (view == null || glass == null) {
            return;
        }
        android.graphics.drawable.Drawable.ConstantState state = glass.getConstantState();
        if (state != null) {
            view.setBackground(state.newDrawable());
        }
    }

    /** The surface under the text: gradient middle, flat colour, or the wallpaper's harmonised tone. */
    private int computeSurface() {
        String mode = store.wallpaperMode();
        if (Store.MODE_GRADIENT.equals(mode)) {
            return Gradient.blend(store.gradientStops());
        }
        Bitmap picture = picture();
        if (picture != null) {
            // Similar colour: the wallpaper's average is pulled toward the theme background, so the
            // picture never fights the palette, and the scrim/text are computed from that mix.
            return Theme.harmonise(background, Wallpapers.averageColour(picture), 0.30f);
        }
        return background;
    }

    /** True for the modes that draw a picture; colour and gradient have nothing to be transparent. */
    private boolean pictureMode() {
        String mode = store.wallpaperMode();
        return Store.MODE_PICTURE.equals(mode) || Store.MODE_ROTATE.equals(mode)
                || Store.MODE_ONLINE.equals(mode);
    }

    /** The one wallpaper bitmap for the current mode, decoded once and reused until it changes. */
    private Bitmap picture() {
        String mode = store.wallpaperMode();
        String key;
        if (Store.MODE_PICTURE.equals(mode)) {
            key = store.wallpaperPath();
        } else if (Store.MODE_ROTATE.equals(mode) || Store.MODE_ONLINE.equals(mode)) {
            key = store.currentPicture();
        } else {
            releaseWallpaper();
            return null;
        }
        if (key == null || key.length() == 0) {
            releaseWallpaper();
            return null;
        }
        if (key.equals(wallpaperKey) && wallpaperBitmap != null && !wallpaperBitmap.isRecycled()) {
            return wallpaperBitmap;
        }
        releaseWallpaper();
        wallpaperBitmap = Store.MODE_PICTURE.equals(mode)
                ? Wallpapers.load(this) : Wallpapers.loadFile(key);
        wallpaperKey = key;
        return wallpaperBitmap;
    }

    /** Frees the decoded picture; the ImageView lets go of it first so nothing is drawn recycled. */
    private void releaseWallpaper() {
        if (wallpaper != null) {
            wallpaper.setImageDrawable(null);
        }
        if (wallpaperBitmap != null && !wallpaperBitmap.isRecycled()) {
            wallpaperBitmap.recycle();
        }
        wallpaperBitmap = null;
        wallpaperKey = "";
    }

    private TextView brandView;

    private TextView brand() {
        return brandView;
    }

    /** Paints the background for the chosen mode: flat colour, gradient, picture or rotation. */
    private void applyBackground() {
        String mode = store.wallpaperMode();
        if (Store.MODE_GRADIENT.equals(mode)) {
            releaseWallpaper();
            scrim.setBackground(new GradientBackdrop(store.gradientStops(),
                    store.gradientAngle()));
            return;
        }
        Bitmap picture = picture();
        if (picture != null) {
            wallpaper.setImageBitmap(picture);
            // Fully opaque by default; a lower percentage lets the theme colour show through.
            wallpaper.setAlpha(store.wallpaperOpacity() / 100f);
            scrim.setVisibility(View.VISIBLE);
            if (!store.wallpaperScrim()) {
                // No colour layer: the picture is exactly what the user chose, and the rail, tiles
                // and cards are transparent glass over it.
                scrim.setBackground(null);
                scrim.setVisibility(View.GONE);
                return;
            }
            // The scrim is tinted with the wallpaper's own harmonised tone, so the left rail and the
            // clock sit on a predictable surface while the picture keeps its character.
            scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Theme.scrim(surface, 0xF2), Theme.scrim(surface, 0xB8),
                            Theme.scrim(surface, 0xD9), Theme.scrim(surface, 0xF5)}));
            return;
        }
        releaseWallpaper();
        scrim.setVisibility(View.VISIBLE);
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
        String signature = store.showIp() + "|" + store.showMemory() + "|" + store.showStorage()
                + "|" + store.showCpu() + "|" + store.showNetwork() + "|" + store.showBandwidth();
        if (signature.equals(statsSignature) && statsRow.getChildCount() > 0) {
            // Same widgets: keep the views, restart the tick that onPause removed.
            ticks.removeCallbacks(statsTick);
            if (store.liveStatsVisible() && statsRow.getVisibility() == View.VISIBLE) {
                ticks.postDelayed(statsTick, 3000);
            }
            return;
        }
        statsSignature = signature;
        statsRow.removeAllViews();
        statsRow.setVisibility(View.GONE);
        statsLine = null;
        statsInLine = 0;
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
        applyGlass(card);
        int pad = Ui.dp(this, 10);
        card.setPadding(pad, Ui.dp(this, 6), pad, Ui.dp(this, 6));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.rightMargin = Ui.dp(this, 8);
        params.bottomMargin = Ui.dp(this, 6);
        card.setLayoutParams(params);

        TextView name = new TextView(this);
        name.setText(label.toUpperCase(Locale.US));
        name.setTextSize(9);
        name.setLetterSpacing(0.08f);
        name.setTextColor(accentGlass);
        card.addView(name);

        TextView reading = new TextView(this);
        reading.setText(value);
        reading.setTextSize(12);
        reading.setTextColor(primaryText);
        reading.setTag(label);
        card.addView(reading);
        if (statsLine == null || statsInLine >= STATS_PER_LINE) {
            statsLine = new LinearLayout(this);
            statsLine.setOrientation(LinearLayout.HORIZONTAL);
            statsRow.addView(statsLine);
            statsInLine = 0;
        }
        statsLine.addView(card);
        statsInLine++;
    }

    /** Updates the readings in place so the 3 s tick never rebuilds the layout. */
    private void updateStats() {
        if (statsRow == null) {
            return;
        }
        for (int line = 0; line < statsRow.getChildCount(); line++) {
            View row = statsRow.getChildAt(line);
            if (!(row instanceof LinearLayout)) {
                continue;
            }
            LinearLayout cards = (LinearLayout) row;
            for (int i = 0; i < cards.getChildCount(); i++) {
                View card = cards.getChildAt(i);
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
    }

    /** Re-tints the existing stat cards in place, so a theme change never rebuilds them. */
    private void styleStats() {
        if (statsRow == null) {
            return;
        }
        for (int line = 0; line < statsRow.getChildCount(); line++) {
            View row = statsRow.getChildAt(line);
            if (!(row instanceof LinearLayout)) {
                continue;
            }
            LinearLayout cards = (LinearLayout) row;
            for (int i = 0; i < cards.getChildCount(); i++) {
                View card = cards.getChildAt(i);
                if (!(card instanceof LinearLayout)) {
                    continue;
                }
                LinearLayout group = (LinearLayout) card;
                if (group.getChildCount() > 0 && group.getChildAt(0) instanceof TextView) {
                    ((TextView) group.getChildAt(0)).setTextColor(accentGlass);
                }
                if (group.getChildCount() > 1 && group.getChildAt(1) instanceof TextView) {
                    ((TextView) group.getChildAt(1)).setTextColor(primaryText);
                }
                applyGlass(card);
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
        // Re-read the theme: the new picture's own tone drives the scrim and the text contrast.
        applyTheme();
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
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        applyTheme();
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
        railView = rail;
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setPadding(Ui.dp(this, 24), Ui.dp(this, 28), Ui.dp(this, 16), Ui.dp(this, 24));

        brandView = new TextView(this);
        brandView.setText("DebloatTV");
        brandView.setTextColor(accentText);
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
        addNav(nav, "System", SECTION_SYSTEM);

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
        content.setPadding(Ui.dp(this, 8), Ui.dp(this, 20), Ui.dp(this, 40), Ui.dp(this, 14));

        content.addView(heroBanner());

        statsRow = new LinearLayout(this);
        statsRow.setOrientation(LinearLayout.VERTICAL);
        statsRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams statsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statsParams.topMargin = Ui.dp(this, 8);
        content.addView(statsRow, statsParams);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headParams.topMargin = Ui.dp(this, 12);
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
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 134));
        shelfParams.topMargin = Ui.dp(this, 8);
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

        toolsScroller = new ScrollView(this);
        toolsScroller.setVerticalScrollBarEnabled(false);
        toolsScroller.setVisibility(View.GONE);
        bodies.addView(toolsScroller, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        toolsBody = new LinearLayout(this);
        toolsBody.setOrientation(LinearLayout.VERTICAL);
        toolsBody.setPadding(0, 0, 0, Ui.dp(this, 12));
        toolsScroller.addView(toolsBody);
        buildTools(toolsBody);

        systemScroller = new ScrollView(this);
        systemScroller.setVerticalScrollBarEnabled(false);
        systemScroller.setVisibility(View.GONE);
        bodies.addView(systemScroller, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        systemBody = new LinearLayout(this);
        systemBody.setOrientation(LinearLayout.VERTICAL);
        systemBody.setPadding(0, 0, 0, Ui.dp(this, 12));
        systemScroller.addView(systemBody);
        buildSystem(systemBody);

        hint = new TextView(this);
        hint.setText(Capabilities.homeMessage());
        hint.setTextColor(secondaryText);
        hint.setTextSize(11);
        hint.setMaxLines(2);
        hint.setEllipsize(android.text.TextUtils.TruncateAt.END);
        hint.setPadding(0, Ui.dp(this, 8), 0, 0);
        content.addView(hint);

        return content;
    }

    /** The Apple TV part: a wide banner that follows whatever tile currently has focus. */
    private View heroBanner() {
        hero = new FrameLayout(this);
        // 190 dp leaves the shelf and the hint line room at 1080p without scrolling the home.
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 190));
        hero.setLayoutParams(params);
        hero.setPadding(Ui.dp(this, 26), Ui.dp(this, 20), Ui.dp(this, 26), Ui.dp(this, 20));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        hero.addView(row, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        heroIcon = new ImageView(this);
        heroIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        row.addView(heroIcon, new LinearLayout.LayoutParams(Ui.dp(this, 112),
                Ui.dp(this, 112)));

        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(Ui.dp(this, 26), 0, 0, 0);
        row.addView(words, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        heroTitle = new TextView(this);
        heroTitle.setTextColor(primaryText);
        heroTitle.setTextSize(30);
        heroTitle.setMaxLines(2);
        heroTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heroTitle.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        words.addView(heroTitle);

        heroSub = new TextView(this);
        heroSub.setTextColor(secondaryText);
        heroSub.setTextSize(13);
        heroSub.setMaxLines(1);
        heroSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heroSub.setPadding(0, Ui.dp(this, 4), 0, 0);
        words.addView(heroSub);

        heroTag = new TextView(this);
        heroTag.setTextColor(accentText);
        heroTag.setTextSize(11);
        heroTag.setMaxLines(1);
        heroTag.setEllipsize(android.text.TextUtils.TruncateAt.END);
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
        paintHero(accentText);
    }

    /** Washes the banner in the focused app's own colour, the way the Apple TV top shelf does. */
    private void paintHero(int colour) {
        heroTint = colour;
        // Stay close to the surface so the large title and the muted subtitle keep their contrast;
        // a pure icon colour can be bright enough to swallow white text.
        int tint = Theme.mix(colour, surface, 0.5f);
        List<Gradient.Stop> wash = new ArrayList<Gradient.Stop>();
        wash.add(new Gradient.Stop((tint & 0x00FFFFFF) | 0x99000000, 0));
        wash.add(new Gradient.Stop((tint & 0x00FFFFFF) | 0x40000000, 55));
        wash.add(new Gradient.Stop((surface & 0x00FFFFFF) | 0xCC000000, 100));
        hero.setBackground(new GradientBackdrop(wash, 0, Ui.dp(this, 18)));
        // Text is measured against the banner's own wash, not the page: the banner is where the
        // icon colour lives, so it is the only place the contrast can be decided correctly.
        int base = Theme.composite(surface, (tint & 0x00FFFFFF) | 0x99000000);
        heroTitle.setTextColor(Theme.textOn(base));
        heroSub.setTextColor(Theme.mutedOn(base));
        heroTag.setTextColor(Theme.ensureContrast(accent, base, 4.5));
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

    /**
     * The app's icon, decoded once per package.
     *
     * <p>Launcher icons arrive at up to 192 px; a 44 dp tile shows 88 px on this screen. Each icon
     * is drawn straight into a {@link #ICON_PX} square, which is a quarter of the pixels and is the
     * bitmap released in {@link #onDestroy()}.</p>
     */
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
        if (loaded == null) {
            return null;
        }
        Drawable small = shrink(loaded);
        iconCache.put(pkg, small);
        return small;
    }

    /** Draws a drawable into one small bitmap instead of keeping the package manager's copy. */
    private Drawable shrink(Drawable icon) {
        int width = icon.getIntrinsicWidth();
        int height = icon.getIntrinsicHeight();
        if (width <= 0 || height <= 0) {
            width = ICON_PX;
            height = ICON_PX;
        }
        try {
            Bitmap bitmap = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            float scale = Math.min(ICON_PX / (float) width, ICON_PX / (float) height);
            canvas.translate((ICON_PX - width * scale) / 2f, (ICON_PX - height * scale) / 2f);
            canvas.scale(scale, scale);
            icon.setBounds(0, 0, width, height);
            icon.draw(canvas);
            iconBitmaps.add(bitmap);
            return new BitmapDrawable(getResources(), bitmap);
        } catch (Throwable ignored) {
            return icon;
        }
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
        int colour = accentText;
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
        action(parent, label, listener, toolButtons);
    }

    private void action(LinearLayout parent, String label, View.OnClickListener listener,
                        List<View> focusables) {
        TextView button = new TextView(this);
        focusables.add(button);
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

    // ---------------------------------------------------------------- system section

    /**
     * The firmware's own settings, one tile per screen this build actually resolves, plus the
     * Home-app and boot controls. A missing screen is a missing tile; nothing is invented.
     */
    private void buildSystem(LinearLayout parent) {
        systemButtons.clear();
        List<OsSettings.Entry> entries = OsSettings.available(this);
        Ui.text(this, parent, "The system settings of this firmware — " + entries.size()
                        + " screens answered here — plus the Home app and boot controls.",
                secondaryText, 12);

        LinearLayout first = new LinearLayout(this);
        first.setOrientation(LinearLayout.HORIZONTAL);
        first.setPadding(0, Ui.dp(this, 14), 0, 0);
        parent.addView(first);
        action(first, "Home & boot", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, SystemActivity.class));
            }
        }, systemButtons);
        action(first, "Boot logo", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, BootLogoActivity.class));
            }
        }, systemButtons);
        action(first, systemLauncherLabel(), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSystemLauncher();
            }
        }, systemButtons);
        action(first, "Backups", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, BackupActivity.class));
            }
        }, systemButtons);

        LinearLayout row = null;
        for (int i = 0; i < entries.size(); i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(0, Ui.dp(this, 8), 0, 0);
                parent.addView(row);
            }
            final OsSettings.Entry entry = entries.get(i);
            action(row, entry.label, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!OsSettings.open(HomeActivity.this, entry)) {
                        Toast.makeText(HomeActivity.this, entry.label + " did not open",
                                Toast.LENGTH_SHORT).show();
                    }
                }
            }, systemButtons);
        }

        Ui.text(this, parent,
                "D-pad scrolls this section. Screens this firmware does not ship are not listed. "
                        + "Every change that rewrites settings takes a backup first.",
                secondaryText, 11);
    }

    private String systemLauncherLabel() {
        SystemHome.App stock = SystemHome.stock(this);
        return stock == null ? "System launcher" : stock.label;
    }

    /** Opens the firmware launcher itself; its own menus stay one press away. */
    private void openSystemLauncher() {
        SystemHome.App stock = SystemHome.stock(this);
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_HOME);
        if (stock != null) {
            intent.setClassName(stock.packageName,
                    stock.component.substring(stock.component.indexOf('/') + 1));
        }
        try {
            startActivity(intent);
        } catch (Throwable problem) {
            Toast.makeText(this, "This firmware has no other launcher", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------------------------------------------------------- sections

    private void showSection(int value) {
        section = value;
        homeBody.setVisibility(value == SECTION_HOME ? View.VISIBLE : View.GONE);
        appsScroller.setVisibility(value == SECTION_APPS ? View.VISIBLE : View.GONE);
        toolsScroller.setVisibility(value == SECTION_TOOLS ? View.VISIBLE : View.GONE);
        systemScroller.setVisibility(value == SECTION_SYSTEM ? View.VISIBLE : View.GONE);
        shelfLabel.setText(value == SECTION_APPS ? "All apps"
                : value == SECTION_TOOLS ? "Tools"
                : value == SECTION_SYSTEM ? "System" : "Your apps");
        for (int i = 0; i < navItems.size(); i++) {
            navItems.get(i).setSelected(i == value);
        }
        placeTiles(value == SECTION_APPS);
        if (value == SECTION_TOOLS || value == SECTION_SYSTEM) {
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
        styleTiles();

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
        applyGlass(tile);
        tile.setPadding(Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 8));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                Ui.dp(this, 112), Ui.dp(this, 118));
        params.rightMargin = Ui.dp(this, 8);
        tile.setLayoutParams(params);

        ImageView iconView = new ImageView(this);
        iconView.setImageDrawable(icon(info));
        tile.addView(iconView, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));

        TextView label = new TextView(this);
        label.setText(name);
        label.setTextColor(onGlass);
        label.setTextSize(10);
        label.setGravity(Gravity.CENTER);
        // Two lines: "Amazon Game Center" used to be cut to "Amazon Game..." on one.
        label.setMaxLines(2);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setLineSpacing(0f, 0.95f);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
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
