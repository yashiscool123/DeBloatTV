package com.debloattv.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Everything the clean home looks like: background mode (flat colour, gradient, picture, rotating
 * folder, online wallpapers), colours, wallpaper sources, weather interval and the home widgets.
 *
 * <p>Built for a remote: every control is focusable, swatches show focus and selection separately,
 * and choosing a colour fills its hex field. Every change can be undone with Defaults or Reset.</p>
 */
public class ThemeActivity extends Activity {

    /** The system all-files screen (API 30+), and the older runtime-permission dialog. */
    private static final int REQUEST_STORAGE = 12;
    private static final int REQUEST_STORAGE_LEGACY = 11;

    private interface ColourTarget {
        int get();

        void set(int colour);

        boolean isBackground();
    }

    private final List<View> backgroundDots = new ArrayList<View>();
    private final List<View> accentDots = new ArrayList<View>();
    private final List<View> gradientPaletteDots = new ArrayList<View>();
    private final List<TextView> stopChips = new ArrayList<TextView>();
    private final List<TextView> angleChips = new ArrayList<TextView>();
    private final List<TextView> intervalChips = new ArrayList<TextView>();
    private final List<TextView> rotateIntervalChips = new ArrayList<TextView>();
    private final List<TextView> modeChips = new ArrayList<TextView>();
    private final List<TextView> categoryChips = new ArrayList<TextView>();
    private final List<TextView> orderChips = new ArrayList<TextView>();
    private final List<TextView> glassChips = new ArrayList<TextView>();
    private final List<TextView> opacityChips = new ArrayList<TextView>();
    private final List<TextView> scrimChips = new ArrayList<TextView>();
    private int wallpaperOpacity = 100;
    private boolean wallpaperScrim = true;
    private final List<ThemeProfile> profiles = new ArrayList<ThemeProfile>();
    private LinearLayout profilesBox;
    private TextView profileStatus;
    private ThemeProfile selectedProfile;
    private String glassStyle = ThemeProfile.GLASS_AUTO;

    private Store store;
    private int background = Theme.DEFAULT_BACKGROUND;
    private int accent = Theme.DEFAULT_ACCENT;
    /** Up to five stops, each with its own colour and its own percentage. */
    private List<Gradient.Stop> stops = new ArrayList<Gradient.Stop>();
    private int gradientAngle = Gradient.DEFAULT_ANGLE;
    private int selectedStop;
    private LinearLayout stopChipsRow;
    private TextView positionLabel;
    private int weatherInterval = Store.DEFAULT_WEATHER_INTERVAL;
    private int rotateMinutes = Store.DEFAULT_ROTATE_MINUTES;
    private String rotateOrder = "sequence";
    private String onlineCategory = WallpaperOnline.DEFAULT_CATEGORY;
    private String mode = Store.MODE_COLOUR;

    private EditText nameField;
    private EditText backgroundHex;
    private EditText accentHex;
    private LinearLayout preview;
    private TextView previewClock;
    private TextView previewGreeting;
    private TextView previewTag;
    private TextView previewWeather;

    private LinearLayout colourPanel;
    private LinearLayout gradientPanel;
    private LinearLayout picturePanel;
    private LinearLayout rotatePanel;
    private LinearLayout onlinePanel;

    private TextView backgroundPicked;
    private TextView accentPicked;
    private TextView gradientPicked;
    private TextView weatherStatus;
    private TextView wallpaperStatus;
    private TextView rotateStatus;
    private TextView onlineStatus;
    private TextView bundledStatus;
    private LinearLayout suggestionsRow;
    /** Set while a picker waits for the user to grant storage access. */
    private Runnable pendingAfterAccess;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);
        background = store.bgColor();
        accent = store.accentColor();
        stops = new ArrayList<Gradient.Stop>(store.gradientStops());
        gradientAngle = store.gradientAngle();
        selectedStop = 0;
        weatherInterval = store.weatherIntervalMinutes();
        rotateMinutes = store.rotateMinutes();
        rotateOrder = store.rotateOrder();
        onlineCategory = store.onlineCategory();
        mode = store.wallpaperMode();
        glassStyle = store.glassStyle();
        wallpaperOpacity = store.wallpaperOpacity();
        wallpaperScrim = store.wallpaperScrim();
        // The current look becomes an exportable profile the first time this screen is opened.
        Profiles.seedCurrent(store);

        LinearLayout root = Ui.screen(this, "Home theme & weather",
                "How the clean home looks and what it shows. Every control works with a TV remote, "
                        + "and Save, Defaults or Reset home undoes anything here.");

        buildPreview(root);
        buildMode(root);
        buildWallpaperOptions(root);
        buildGlass(root);
        buildBundled(root);
        buildColour(root, "Accent colour", false);
        buildGradient(root);
        buildPicture(root);
        buildRotation(root);
        buildOnline(root);
        buildName(root);
        buildWeather(root);
        buildWidgets(root);
        buildProfiles(root);

        LinearLayout actions = Ui.row(this, root);
        Ui.button(this, actions, "Save", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                save();
            }
        });
        Ui.button(this, actions, "Defaults", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                resetToDefaults(false);
            }
        });
        Ui.button(this, actions, "Reset home", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmReset();
            }
        });
        Ui.button(this, actions, "Backups", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new android.content.Intent(ThemeActivity.this,
                        BackupActivity.class));
            }
        });

        Ui.section(this, root, "How it is used");
        Ui.text(this, root,
                "A picture sits behind a scrim in your background colour so text stays readable. "
                        + "Rotation changes the picture on the interval you pick while the home is on "
                        + "screen. Online wallpapers come from Wallhaven (public, no account).",
                Ui.MUTED, 12);

        updateModeVisibility();
    }

    // ---------------------------------------------------------------- preview

    private void buildPreview(LinearLayout root) {
        Ui.section(this, root, "Preview");
        preview = new LinearLayout(this);
        preview.setOrientation(LinearLayout.VERTICAL);
        preview.setPadding(Ui.dp(this, 22), Ui.dp(this, 16), Ui.dp(this, 22), Ui.dp(this, 16));

        previewTag = new TextView(this);
        previewTag.setText("YOUR APPS");
        previewTag.setTextSize(10);
        previewTag.setAllCaps(true);
        preview.addView(previewTag);

        previewClock = new TextView(this);
        previewClock.setText("00:18");
        previewClock.setTextSize(44);
        preview.addView(previewClock);

        previewGreeting = new TextView(this);
        previewGreeting.setText("Good evening");
        previewGreeting.setTextSize(13);
        preview.addView(previewGreeting);

        previewWeather = new TextView(this);
        previewWeather.setText("25°  ·  Clear  ·  now");
        previewWeather.setTextSize(12);
        preview.addView(previewWeather);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Ui.dp(this, 4);
        root.addView(preview, params);
        updatePreview();
    }

    private void updatePreview() {
        if (Store.MODE_GRADIENT.equals(mode)) {
            // The real renderer, so the preview shows the same angles and stop positions as home.
            preview.setBackground(new GradientBackdrop(stops, gradientAngle, Ui.dp(this, 10)));
        } else {
            GradientDrawable shape = new GradientDrawable();
            shape.setColor(background);
            shape.setCornerRadius(Ui.dp(this, 10));
            shape.setStroke(Ui.dp(this, 1),
                    Theme.shade(background, Theme.isLight(background) ? 0.8f : 1.6f));
            preview.setBackground(shape);
        }
        int textBase = Store.MODE_GRADIENT.equals(mode) ? Gradient.blend(stops) : background;

        previewClock.setTextColor(Theme.primaryText(textBase));
        previewGreeting.setTextColor(Theme.secondaryText(textBase));
        previewWeather.setTextColor(Theme.secondaryText(textBase));
        previewTag.setTextColor(accent);
        previewTag.setText(Store.MODE_COLOUR.equals(mode) || Store.MODE_GRADIENT.equals(mode)
                ? "YOUR APPS" : "WALLPAPER · " + mode);
        refreshDots();
    }

    // ---------------------------------------------------------------- mode

    private void buildMode(LinearLayout root) {
        Ui.section(this, root, "Background");
        LinearLayout row = Ui.row(this, root);
        addMode(row, Store.MODE_COLOUR, "Colour only");
        addMode(row, Store.MODE_GRADIENT, "Gradient");
        addMode(row, Store.MODE_PICTURE, "One picture");
        addMode(row, Store.MODE_ROTATE, "Rotating folder");
        addMode(row, Store.MODE_ONLINE, "Online service");
        styleModes();

        colourPanel = new LinearLayout(this);
        colourPanel.setOrientation(LinearLayout.VERTICAL);
        root.addView(colourPanel);
        buildColour(colourPanel, "Background colour", true);

        gradientPanel = new LinearLayout(this);
        gradientPanel.setOrientation(LinearLayout.VERTICAL);
        root.addView(gradientPanel);

        picturePanel = new LinearLayout(this);
        picturePanel.setOrientation(LinearLayout.VERTICAL);
        root.addView(picturePanel);

        rotatePanel = new LinearLayout(this);
        rotatePanel.setOrientation(LinearLayout.VERTICAL);
        root.addView(rotatePanel);

        onlinePanel = new LinearLayout(this);
        onlinePanel.setOrientation(LinearLayout.VERTICAL);
        root.addView(onlinePanel);
    }

    private void addMode(LinearLayout row, final String value, String label) {
        TextView chip = Ui.chip(this, row, label, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mode = value;
                styleModes();
                updateModeVisibility();
                updatePreview();
                android.util.Log.i("DebloatTV", "theme: mode " + value);
                if (Store.MODE_ROTATE.equals(value) && store.rotateFolder().length() == 0) {
                    // An empty rotating folder paints nothing, so ask for one straight away.
                    pickFolder(null);
                }
            }
        });
        chip.setTag(value);
        chip.setContentDescription("Background: " + label);
        modeChips.add(chip);
    }

    private void styleModes() {
        for (TextView chip : modeChips) {
            Ui.styleChip(chip, chip.getTag().equals(mode));
        }
    }

    private void updateModeVisibility() {
        colourPanel.setVisibility(Store.MODE_COLOUR.equals(mode) ? View.VISIBLE : View.GONE);
        gradientPanel.setVisibility(Store.MODE_GRADIENT.equals(mode) ? View.VISIBLE : View.GONE);
        picturePanel.setVisibility(Store.MODE_PICTURE.equals(mode) ? View.VISIBLE : View.GONE);
        rotatePanel.setVisibility(Store.MODE_ROTATE.equals(mode) ? View.VISIBLE : View.GONE);
        onlinePanel.setVisibility(Store.MODE_ONLINE.equals(mode) ? View.VISIBLE : View.GONE);
    }

    // ---------------------------------------------------------------- colours

    private void buildColour(LinearLayout root, String title, boolean isBackground) {
        Ui.section(this, root, title);
        TextView picked = Ui.text(this, root, "", Ui.MUTED, 12);
        if (isBackground) {
            backgroundPicked = picked;
        } else {
            accentPicked = picked;
        }
        buildSwatches(root, isBackground ? Theme.BACKGROUND_PRESETS : Theme.ACCENT_PRESETS,
                isBackground, isBackground ? backgroundDots : accentDots);

        LinearLayout custom = Ui.row(this, root);
        final EditText hex = new EditText(this);
        hex.setSingleLine(true);
        hex.setHint(isBackground ? "#0B0C10" : "#FF6A3D");
        hex.setText(Theme.hex(isBackground ? background : accent));
        hex.setTextSize(14);
        hex.setContentDescription(isBackground ? "Background hex colour" : "Accent hex colour");
        allowDpadEscape(hex);
        LinearLayout.LayoutParams hexParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        custom.addView(hex, hexParams);
        if (isBackground) {
            backgroundHex = hex;
        } else {
            accentHex = hex;
        }

        Button apply = new Button(this);
        apply.setText("Apply");
        apply.setAllCaps(false);
        apply.setTextColor(Ui.ACCENT);
        apply.setBackgroundResource(R.drawable.row_bg);
        apply.setPadding(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 16), Ui.dp(this, 6));
        LinearLayout.LayoutParams applyParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        applyParams.leftMargin = Ui.dp(this, 8);
        custom.addView(apply, applyParams);
        apply.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int value = isBackground ? background : accent;
                int parsed = Theme.parse(hex.getText().toString(), value);
                if (isBackground) {
                    background = parsed;
                } else {
                    accent = parsed;
                }
                showHex(isBackground, parsed);
                updatePreview();
                android.util.Log.i("DebloatTV", "theme: typed "
                        + (isBackground ? "background " : "accent ") + Theme.hex(parsed));
            }
        });

        showHex(isBackground, isBackground ? background : accent);
        refreshDots();
    }

    /** Builds a focusable swatch row: browsing fills the hex field, OK selects the colour. */
    private void buildSwatches(LinearLayout parent, String[] presets, final boolean isBackground,
                               final List<View> target) {
        LinearLayout dots = Ui.row(this, parent);
        for (String preset : presets) {
            final int colour = Theme.parse(preset, isBackground ? background : accent);
            final View dot = new View(this);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    Ui.dp(this, 48), Ui.dp(this, 48));
            params.rightMargin = Ui.dp(this, 10);
            params.topMargin = Ui.dp(this, 8);
            dot.setLayoutParams(params);
            dot.setTag(colour);
            dot.setContentDescription("Colour " + Theme.hex(colour));
            dot.setFocusable(true);
            dot.setFocusableInTouchMode(true);
            dot.setClickable(true);
            dot.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    refreshDots();
                    if (hasFocus) {
                        showHex(isBackground, colour);
                        android.util.Log.i("DebloatTV", "theme: browsing "
                                + (isBackground ? "background " : "accent ") + Theme.hex(colour));
                    }
                }
            });
            dot.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (isBackground) {
                        background = colour;
                    } else {
                        accent = colour;
                    }
                    showHex(isBackground, colour);
                    updatePreview();
                    android.util.Log.i("DebloatTV", "theme: picked "
                            + (isBackground ? "background " : "accent ") + Theme.hex(colour));
                }
            });
            dots.addView(dot);
            target.add(dot);
        }
    }

    private void showHex(boolean isBackground, int colour) {
        EditText field = isBackground ? backgroundHex : accentHex;
        if (field != null) {
            field.setText(Theme.hex(colour));
        }
        TextView picked = isBackground ? backgroundPicked : accentPicked;
        if (picked != null) {
            picked.setText((isBackground ? "Background " : "Accent ") + Theme.hex(colour)
                    + (Theme.isLight(colour) ? "  ·  light" : "  ·  dark"));
        }
    }

    private void refreshDots() {
        styleAll(backgroundDots, background);
        styleAll(accentDots, accent);
        refreshGradientDots();
    }

    private void styleAll(List<View> dots, int selectedColour) {
        for (View dot : dots) {
            styleDot(dot, ((Integer) dot.getTag()).intValue(),
                    ((Integer) dot.getTag()).intValue() == selectedColour, dot.hasFocus());
        }
    }

    private void styleDot(View dot, int colour, boolean selected, boolean focused) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setColor(colour);
        shape.setCornerRadius(Ui.dp(this, 24));
        int width = Ui.dp(this, focused ? 4 : (selected ? 3 : 1));
        int stroke = focused ? 0xFFFFFFFF
                : (selected ? accent : (Theme.isLight(colour) ? 0x55000000 : 0x55FFFFFF));
        shape.setStroke(width, stroke);
        dot.setBackground(shape);
    }

    // ---------------------------------------------------------------- bundled pictures

    private void buildBundled(LinearLayout root) {
        Ui.section(this, root, "Wallpapers included with the app");
        bundledStatus = Ui.text(this, root, "", Ui.MUTED, 12);
        updateBundledStatus();
        LinearLayout row = Ui.row(this, root);
        Ui.button(this, row, "Copy to Downloads", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyBundled();
            }
        });
        Ui.button(this, row, "Use wallpapers folder", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                usePicturesFolder();
            }
        });
    }

    private void updateBundledStatus() {
        if (bundledStatus == null) {
            return;
        }
        int bundled = BundledWallpapers.count(this);
        if (bundled == 0) {
            bundledStatus.setText("This build has no bundled pictures (the Wallpapers folder was not "
                    + "present when it was built). Device pictures still work.");
            return;
        }
        int copied = BundledWallpapers.existingInPictures(this);
        File dir = BundledWallpapers.picturesDir(this);
        bundledStatus.setText(bundled + " pictures inside the app · " + copied
                + " already in " + (dir == null ? "Download/" + Wallpapers.FOLDER
                        : dir.getAbsolutePath())
                + ". Copy them once, then they behave like any photo on the device.");
        if (!Wallpapers.usingPublicFolder(this)
                && Wallpapers.storageGranted(this)) {
            bundledStatus.setText(bundledStatus.getText()
                    + "\nDownload/" + Wallpapers.FOLDER + " is not writable on this firmware, so the "
                    + "app's own folder is used instead.");
        }
    }

    private void copyBundled() {
        ensureStorageAccess("Copying bundled wallpapers", new Runnable() {
            @Override
            public void run() {
                copyBundledNow();
            }
        });
    }

    private void copyBundledNow() {
        Toast.makeText(this, "Copying wallpapers…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final BundledWallpapers.Result result =
                        BundledWallpapers.copyToPictures(ThemeActivity.this);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        updateBundledStatus();
                        if (result.folder == null || (result.copied == 0 && result.failed > 0)) {
                            String reason = result.problem == null || result.problem.length() == 0
                                    ? Wallpapers.folderProblem(ThemeActivity.this) : result.problem;
                            Toast.makeText(ThemeActivity.this,
                                    "Could not copy the pictures: " + reason,
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        String where = result.folder.getAbsolutePath();
                        String failed = result.failed > 0
                                ? " (" + result.failed + " failed: " + result.problem + ")" : "";
                        Toast.makeText(ThemeActivity.this,
                                (result.copied == 0 ? "Already there: " + where
                                        : result.copied + " picture(s) copied to " + where) + failed,
                                Toast.LENGTH_LONG).show();
                        android.util.Log.i("DebloatTV", "wallpapers: copied " + result.copied
                                + ", failed " + result.failed + " -> " + where);
                    }
                });
            }
        }, "dtv-copy-wallpapers").start();
    }

    // ---------------------------------------------------------------- storage access

    /**
     * Folder and picture pickers only work on shared storage. Android TV 11+ (Android TV 14 here)
     * keeps every folder outside the app hidden until all-files access is granted, and a runtime
     * READ_EXTERNAL_STORAGE grant does not replace it; Android 6-10 needs that runtime grant. Ask in
     * the one system screen that actually grants it, then run what the user pressed instead of
     * showing an empty folder list.
     */
    private void ensureStorageAccess(String what, Runnable then) {
        if (Wallpapers.storageGranted(this)) {
            then.run();
            return;
        }
        pendingAfterAccess = then;
        if (!openStorageSettings()) {
            pendingAfterAccess = null;
            Toast.makeText(this, what + " needs storage access.\n" + Wallpapers.storageProblem(this),
                    Toast.LENGTH_LONG).show();
        }
    }

    /** Opens the system screen for all-files access (API 30+) or the runtime dialog (API 23-29). */
    private boolean openStorageSettings() {
        int sdk = android.os.Build.VERSION.SDK_INT;
        if (sdk >= 30) {
            try {
                startActivityForResult(new android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:" + getPackageName())), REQUEST_STORAGE);
                android.util.Log.i("DebloatTV", "theme: storage access screen opened");
                return true;
            } catch (Exception perApp) {
                android.util.Log.i("DebloatTV", "theme: no per-app all-files screen: " + perApp);
            }
            try {
                startActivityForResult(new android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                        REQUEST_STORAGE);
                return true;
            } catch (Exception allApps) {
                android.util.Log.i("DebloatTV", "theme: no all-files screen: " + allApps);
            }
            return false;
        }
        if (sdk >= 23) {
            requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_STORAGE_LEGACY);
            return true;
        }
        return false;
    }

    /** Runs the picker that was waiting for storage access, once it is really granted. */
    private void runPendingAccess() {
        if (pendingAfterAccess == null || !Wallpapers.storageGranted(this)) {
            return;
        }
        Runnable next = pendingAfterAccess;
        pendingAfterAccess = null;
        android.util.Log.i("DebloatTV", "theme: storage access granted, continuing");
        next.run();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Covers access granted outside this app (adb appops, a TV settings app) while it was open.
        runPendingAccess();
        updateWallpaperStatus();
        updateRotateStatus();
        updateBundledStatus();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQUEST_STORAGE && requestCode != REQUEST_STORAGE_LEGACY) {
            return;
        }
        if (Wallpapers.storageGranted(this)) {
            runPendingAccess();
        } else {
            pendingAfterAccess = null;
            Toast.makeText(this, "Storage access was not granted.\n"
                    + Wallpapers.storageProblem(this), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_STORAGE) {
            return;
        }
        if (Wallpapers.storageGranted(this)) {
            Toast.makeText(this, "Storage access granted", Toast.LENGTH_SHORT).show();
            runPendingAccess();
        } else {
            pendingAfterAccess = null;
            Toast.makeText(this, "Storage access is still off.\n"
                    + Wallpapers.storageProblem(this), Toast.LENGTH_LONG).show();
        }
    }

    /** Points the rotation at Download/Wallpapers, so copied wallpapers are used immediately. */
    private void usePicturesFolder() {
        ensureStorageAccess("Using the device Pictures folder", new Runnable() {
            @Override
            public void run() {
                usePicturesFolderNow();
            }
        });
    }

    private void usePicturesFolderNow() {
        File dir = BundledWallpapers.picturesDir(this);
        if (dir == null || Wallpapers.picturesIn(dir).isEmpty()) {
            Toast.makeText(this, "Press Copy to Downloads first", Toast.LENGTH_LONG).show();
            return;
        }
        store.setRotateFolder(dir.getAbsolutePath());
        mode = Store.MODE_ROTATE;
        styleModes();
        updateModeVisibility();
        updateRotateStatus();
        updatePreview();
        Toast.makeText(this, "Rotation folder: " + dir.getAbsolutePath(), Toast.LENGTH_LONG).show();
        android.util.Log.i("DebloatTV", "theme: rotation folder = " + dir.getAbsolutePath());
    }

    // ---------------------------------------------------------------- gradient

    private void buildGradient(LinearLayout root) {
        Ui.section(this, gradientPanel, "Gradient colours");
        gradientPicked = Ui.text(this, gradientPanel, "", Ui.MUTED, 12);
        Ui.text(this, gradientPanel,
                "Up to five colours in one gradient. Pick a stop, give it a colour and set where it "
                        + "sits in percent; the angle sets which way the colours run.", Ui.MUTED, 11);

        stopChipsRow = Ui.row(this, gradientPanel);
        for (int i = 0; i < Gradient.MAX_STOPS; i++) {
            final int index = i;
            TextView chip = Ui.chip(this, stopChipsRow, "Stop " + (i + 1),
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            selectedStop = index;
                            refreshGradientUi();
                        }
                    });
            chip.setContentDescription("Gradient stop " + (i + 1));
            stopChips.add(chip);
        }

        LinearLayout addRow = Ui.row(this, gradientPanel);
        Ui.button(this, addRow, "Add colour", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                addStop();
            }
        });
        Ui.button(this, addRow, "Remove colour", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                removeStop();
            }
        });

        Ui.text(this, gradientPanel, "Colour for the selected stop", Ui.MUTED, 11);
        buildPalette(gradientPanel, 0, 9);
        buildPalette(gradientPanel, 9, Gradient.PALETTE.length);

        positionLabel = Ui.text(this, gradientPanel, "", Ui.MUTED, 12);
        LinearLayout positionRow = Ui.row(this, gradientPanel);
        positionButton(positionRow, "−10%", -10);
        positionButton(positionRow, "−5%", -5);
        positionButton(positionRow, "+5%", 5);
        positionButton(positionRow, "+10%", 10);

        Ui.text(this, gradientPanel, "Direction", Ui.MUTED, 11);
        LinearLayout angleRow = Ui.row(this, gradientPanel);
        for (final int degrees : Gradient.ANGLES) {
            TextView chip = Ui.chip(this, angleRow, degrees + "°", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    gradientAngle = degrees;
                    refreshGradientUi();
                }
            });
            chip.setContentDescription("Gradient at " + degrees + " degrees");
            angleChips.add(chip);
        }
        refreshGradientUi();
    }

    private void buildPalette(LinearLayout parent, int from, int to) {
        LinearLayout dots = Ui.row(this, parent);
        for (int i = from; i < to; i++) {
            final int colour = Gradient.parseColor(Gradient.PALETTE[i], Theme.DEFAULT_ACCENT);
            final View dot = new View(this);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    Ui.dp(this, 44), Ui.dp(this, 44));
            params.rightMargin = Ui.dp(this, 8);
            params.topMargin = Ui.dp(this, 6);
            dot.setLayoutParams(params);
            dot.setTag(colour);
            dot.setContentDescription("Gradient colour " + Gradient.hex(colour));
            dot.setFocusable(true);
            dot.setFocusableInTouchMode(true);
            dot.setClickable(true);
            dot.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    refreshGradientDots();
                }
            });
            dot.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    setStopColour(colour);
                }
            });
            dots.addView(dot);
            gradientPaletteDots.add(dot);
        }
    }

    private void positionButton(LinearLayout row, String label, final int delta) {
        Ui.button(this, row, label, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                nudgeStop(delta);
            }
        });
    }

    private void setStopColour(int colour) {
        if (stops.isEmpty()) {
            return;
        }
        selectedStop = Gradient.clamp(selectedStop, 0, stops.size() - 1);
        stops.set(selectedStop, stops.get(selectedStop).withColor(colour));
        refreshGradientUi();
        android.util.Log.i("DebloatTV", "theme: gradient stop " + (selectedStop + 1) + " = "
                + Gradient.hex(colour));
    }

    /** Moves the selected stop inside the gap its neighbours leave, so the order never flips. */
    private void nudgeStop(int delta) {
        if (stops.isEmpty()) {
            return;
        }
        selectedStop = Gradient.clamp(selectedStop, 0, stops.size() - 1);
        int min = selectedStop == 0 ? 0 : stops.get(selectedStop - 1).position + 1;
        int max = selectedStop == stops.size() - 1 ? 100 : stops.get(selectedStop + 1).position - 1;
        int target = Gradient.clamp(stops.get(selectedStop).position + delta, min, Math.max(min, max));
        if (selectedStop == 0) {
            target = 0;
        } else if (selectedStop == stops.size() - 1) {
            target = 100;
        }
        if (target == stops.get(selectedStop).position) {
            return;
        }
        stops.set(selectedStop, stops.get(selectedStop).withPosition(target));
        refreshGradientUi();
        android.util.Log.i("DebloatTV", "theme: gradient stop " + (selectedStop + 1)
                + " at " + target + "%");
    }

    /** Inserts a colour in the widest gap, which is where a user usually wants a third stop. */
    private void addStop() {
        if (stops.size() >= Gradient.MAX_STOPS) {
            Toast.makeText(this, "Five colours is the limit", Toast.LENGTH_SHORT).show();
            return;
        }
        int best = 0;
        int widest = -1;
        for (int i = 0; i < stops.size() - 1; i++) {
            int gap = stops.get(i + 1).position - stops.get(i).position;
            if (gap > widest) {
                widest = gap;
                best = i;
            }
        }
        int position = (stops.get(best).position + stops.get(best + 1).position) / 2;
        int colour = Gradient.at(stops, position / 100f);
        if (stops.get(best).color == colour && stops.get(best + 1).color == colour) {
            colour = accent;
        }
        stops.add(best + 1, new Gradient.Stop(colour, position));
        selectedStop = best + 1;
        refreshGradientUi();
    }

    private void removeStop() {
        if (stops.size() <= Gradient.MIN_STOPS) {
            Toast.makeText(this, "A gradient needs two colours", Toast.LENGTH_SHORT).show();
            return;
        }
        selectedStop = Gradient.clamp(selectedStop, 0, stops.size() - 1);
        stops.remove(selectedStop);
        selectedStop = Gradient.clamp(selectedStop, 0, stops.size() - 1);
        refreshGradientUi();
    }

    private void refreshGradientUi() {
        selectedStop = Gradient.clamp(selectedStop, 0, Math.max(0, stops.size() - 1));
        for (int i = 0; i < stopChips.size(); i++) {
            TextView chip = stopChips.get(i);
            boolean used = i < stops.size();
            chip.setVisibility(used ? View.VISIBLE : View.GONE);
            if (!used) {
                continue;
            }
            chip.setText("Stop " + (i + 1) + " · " + stops.get(i).position + "%");
            Ui.styleChip(chip, i == selectedStop);
        }
        if (gradientPicked != null) {
            StringBuilder text = new StringBuilder();
            text.append(stops.size()).append(stops.size() == 1 ? " colour" : " colours")
                    .append("  ·  ").append(gradientAngle).append("°\n");
            for (int i = 0; i < stops.size(); i++) {
                if (i > 0) {
                    text.append("  →  ");
                }
                text.append(Gradient.hex(stops.get(i).color)).append(' ')
                        .append(stops.get(i).position).append('%');
            }
            gradientPicked.setText(text.toString());
        }
        if (positionLabel != null && !stops.isEmpty()) {
            positionLabel.setText("Stop " + (selectedStop + 1) + " starts at "
                    + stops.get(selectedStop).position + "% along the gradient");
        }
        for (TextView chip : angleChips) {
            Ui.styleChip(chip, chip.getText().toString().equals(gradientAngle + "°"));
        }
        refreshGradientDots();
        updatePreview();
    }

    private void refreshGradientDots() {
        if (stops.isEmpty()) {
            return;
        }
        int chosen = stops.get(Gradient.clamp(selectedStop, 0, stops.size() - 1)).color;
        for (View dot : gradientPaletteDots) {
            int colour = ((Integer) dot.getTag()).intValue();
            styleDot(dot, colour, colour == chosen, dot.hasFocus());
        }
    }

    // ---------------------------------------------------------------- picture

    private void buildPicture(LinearLayout root) {
        Ui.section(this, picturePanel, "Picture");
        wallpaperStatus = Ui.text(this, picturePanel, "", Ui.MUTED, 12);
        updateWallpaperStatus();
        LinearLayout row = Ui.row(this, picturePanel);
        Ui.button(this, row, "Choose picture…", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseWallpaper();
            }
        });
        Ui.button(this, row, "Remove picture", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Wallpapers.clear(ThemeActivity.this);
                store.setCurrentPicture("", 0);
                updateWallpaperStatus();
            }
        });
    }

    private void updateWallpaperStatus() {
        if (wallpaperStatus == null) {
            return;
        }
        String path = store.wallpaperPath();
        String problem = Wallpapers.storageProblem(this);
        wallpaperStatus.setText(path.length() == 0
                ? (problem.length() == 0
                        ? "No picture chosen yet: pick one from Pictures, Download or DCIM."
                        : "No picture chosen yet. " + problem)
                : "Picture: " + new File(path).getName()
                + "  ·  shown behind a scrim in your background colour");
    }

    private void chooseWallpaper() {
        ensureStorageAccess("Choosing a picture", new Runnable() {
            @Override
            public void run() {
                chooseWallpaperNow();
            }
        });
    }

    private void chooseWallpaperNow() {
        final List<File> images = Wallpapers.scan(this);
        if (images.isEmpty()) {
            Toast.makeText(this, "No pictures found in Pictures, Download or DCIM",
                    Toast.LENGTH_LONG).show();
            return;
        }
        String[] names = new String[images.size()];
        for (int i = 0; i < images.size(); i++) {
            names[i] = images.get(i).getName();
        }
        new AlertDialog.Builder(this)
                .setTitle("Pictures on this device")
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String problem = Wallpapers.use(ThemeActivity.this, images.get(which));
                        if (problem == null) {
                            mode = Store.MODE_PICTURE;
                            styleModes();
                            updateModeVisibility();
                            updatePreview();
                            updateWallpaperStatus();
                            Toast.makeText(ThemeActivity.this, "Wallpaper set", Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(ThemeActivity.this, "Could not use it: " + problem,
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ---------------------------------------------------------------- rotating folder

    private void buildRotation(LinearLayout root) {
        Ui.section(this, rotatePanel, "Rotating folder");
        rotateStatus = Ui.text(this, rotatePanel, "", Ui.MUTED, 12);
        updateRotateStatus();
        LinearLayout row = Ui.row(this, rotatePanel);
        Ui.button(this, row, "Choose folder…", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickFolder(android.os.Environment.getExternalStorageDirectory());
            }
        });

        Ui.text(this, rotatePanel, "Order", Ui.MUTED, 11);
        LinearLayout orderRow = Ui.row(this, rotatePanel);
        addOrder(orderRow, "sequence", "In order");
        addOrder(orderRow, "random", "Random");
        styleOrders();

        Ui.text(this, rotatePanel, "Change every", Ui.MUTED, 11);
        LinearLayout intervals = Ui.row(this, rotatePanel);
        for (final int minutes : Store.ROTATE_INTERVALS) {
            TextView chip = Ui.chip(this, intervals, intervalLabel(minutes),
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            rotateMinutes = minutes;
                            styleRotateIntervals();
                            updateRotateStatus();
                        }
                    });
            chip.setTag(minutes);
            rotateIntervalChips.add(chip);
        }
        styleRotateIntervals();
    }

    private void addOrder(LinearLayout row, final String value, String label) {
        TextView chip = Ui.chip(this, row, label, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                rotateOrder = value;
                styleOrders();
                updateRotateStatus();
            }
        });
        chip.setTag(value);
        chip.setContentDescription("Rotation order: " + label);
        orderChips.add(chip);
    }

    private void styleOrders() {
        for (TextView chip : orderChips) {
            Ui.styleChip(chip, chip.getTag().equals(rotateOrder));
        }
    }

    private void styleRotateIntervals() {
        for (TextView chip : rotateIntervalChips) {
            Ui.styleChip(chip, ((Integer) chip.getTag()).intValue() == rotateMinutes);
        }
    }

    private void updateRotateStatus() {
        if (rotateStatus == null) {
            return;
        }
        String folder = store.rotateFolder();
        int count = folder.length() == 0 ? 0 : Wallpapers.picturesIn(new File(folder)).size();
        String text = folder.length() == 0
                ? "No folder chosen. Pick a folder with pictures; this option changes the home "
                + "background on its own."
                : count + " picture(s) in " + folder + " · " + rotateOrder
                + " · every " + intervalLabel(rotateMinutes);
        String problem = Wallpapers.storageProblem(this);
        if (problem.length() > 0) {
            text = "Storage access is off. " + problem + "\n\n" + text;
        }
        rotateStatus.setText(text);
    }

    private void pickFolder(final File dir) {
        ensureStorageAccess("Choosing a folder", new Runnable() {
            @Override
            public void run() {
                pickFolderNow(dir);
            }
        });
    }

    /**
     * Storage volumes, then folder-by-folder navigation. A folder the firmware will not list is
     * reported with the reason and a button to the storage screen, never as an empty list.
     */
    private void pickFolderNow(final File dir) {
        if (dir == null || !dir.isDirectory()) {
            showVolumes();
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            showUnreadable(dir);
            return;
        }
        final List<File> folders = new ArrayList<File>();
        for (File child : children) {
            if (child.isDirectory() && !child.getName().startsWith(".")) {
                folders.add(child);
            }
        }
        Collections.sort(folders, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });

        int pictures = Wallpapers.picturesIn(dir).size();
        final String[] labels = new String[folders.size() + 2];
        labels[0] = "Use this folder (" + pictures + " pictures)";
        labels[1] = ".. up";
        for (int i = 0; i < folders.size(); i++) {
            labels[i + 2] = folders.get(i).getName() + "/";
        }

        new AlertDialog.Builder(this)
                .setTitle(dir.getAbsolutePath())
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            if (Wallpapers.picturesIn(dir).isEmpty()) {
                                Toast.makeText(ThemeActivity.this, "No pictures in this folder",
                                        Toast.LENGTH_LONG).show();
                                return;
                            }
                            store.setRotateFolder(dir.getAbsolutePath());
                            mode = Store.MODE_ROTATE;
                            styleModes();
                            updateModeVisibility();
                            updateRotateStatus();
                            updatePreview();
                            Toast.makeText(ThemeActivity.this,
                                    "Folder set: " + dir.getAbsolutePath(), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (which == 1) {
                            if (Wallpapers.isVolume(ThemeActivity.this, dir)) {
                                showVolumes();
                            } else {
                                pickFolderNow(dir.getParentFile());
                            }
                            return;
                        }
                        pickFolderNow(folders.get(which - 2));
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Internal storage, memory cards and USB drives, so a folder outside the home volume is reachable. */
    private void showVolumes() {
        final List<File> volumes = Wallpapers.volumes(this);
        if (volumes.isEmpty()) {
            String problem = Wallpapers.storageProblem(this);
            Toast.makeText(this, problem.length() == 0
                    ? "No storage volume is mounted"
                    : "No folder is readable. " + problem, Toast.LENGTH_LONG).show();
            return;
        }
        final File primary = android.os.Environment.getExternalStorageDirectory();
        String[] labels = new String[volumes.size()];
        for (int i = 0; i < volumes.size(); i++) {
            File volume = volumes.get(i);
            labels[i] = (volume.getAbsolutePath().equals(primary.getAbsolutePath())
                    ? "Internal storage  ·  " : "Removable storage  ·  ")
                    + volume.getAbsolutePath();
        }
        new AlertDialog.Builder(this)
                .setTitle("Where are the pictures?")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        pickFolderNow(volumes.get(which));
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** A folder whose contents the firmware would not list; say why and offer the fix. */
    private void showUnreadable(final File dir) {
        String problem = Wallpapers.storageProblem(this);
        new AlertDialog.Builder(this)
                .setTitle("This folder cannot be read")
                .setMessage(dir.getAbsolutePath() + "\n\n" + (problem.length() == 0
                        ? "The firmware returned no listing for it."
                        : problem))
                .setPositiveButton("Storage access", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        openStorageSettings();
                    }
                })
                .setNeutralButton("Volumes", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        showVolumes();
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    // ---------------------------------------------------------------- online

    private void buildOnline(LinearLayout root) {
        Ui.section(this, onlinePanel, "Online wallpapers");
        onlineStatus = Ui.text(this, onlinePanel, "", Ui.MUTED, 12);
        LinearLayout categories = Ui.row(this, onlinePanel);
        for (final String category : WallpaperOnline.CATEGORIES) {
            TextView chip = Ui.chip(this, categories, category, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    onlineCategory = category;
                    styleCategories();
                    loadSuggestions();
                }
            });
            chip.setTag(category);
            chip.setContentDescription("Wallpaper category " + category);
            categoryChips.add(chip);
        }
        styleCategories();

        LinearLayout row = Ui.row(this, onlinePanel);
        Ui.button(this, row, "Show suggestions", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadSuggestions();
            }
        });
        Ui.button(this, row, "Use random from category", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                useRandomOnline();
            }
        });

        suggestionsRow = new LinearLayout(this);
        suggestionsRow.setOrientation(LinearLayout.HORIZONTAL);
        onlinePanel.addView(suggestionsRow);
        updateOnlineStatus();
        loadSuggestions();
    }

    private void styleCategories() {
        for (TextView chip : categoryChips) {
            Ui.styleChip(chip, chip.getTag().equals(onlineCategory));
        }
    }

    private void updateOnlineStatus() {
        onlineStatus.setText("Category: " + onlineCategory
                + "  ·  suggestions come from Wallhaven (public API, no account)");
    }

    private void loadSuggestions() {
        updateOnlineStatus();
        if (suggestionsRow == null) {
            return;
        }
        suggestionsRow.removeAllViews();
        TextView loading = Ui.text(this, suggestionsRow, "loading…", Ui.MUTED, 12);
        loading.setTag("loading");
        WallpaperOnline.suggest(onlineCategory, new WallpaperOnline.Callback() {
            @Override
            public void onSuggestions(final List<WallpaperOnline.Suggestion> suggestions) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        renderSuggestions(suggestions);
                    }
                });
            }

            @Override
            public void onError(final String message) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        suggestionsRow.removeAllViews();
                        Ui.text(ThemeActivity.this, suggestionsRow, message, Ui.MUTED, 12);
                    }
                });
            }
        });
    }

    private void renderSuggestions(final List<WallpaperOnline.Suggestion> suggestions) {
        suggestionsRow.removeAllViews();
        for (final WallpaperOnline.Suggestion suggestion : suggestions) {
            final ImageView thumb = new ImageView(this);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    Ui.dp(this, 176), Ui.dp(this, 99));
            params.rightMargin = Ui.dp(this, 10);
            params.topMargin = Ui.dp(this, 8);
            thumb.setLayoutParams(params);
            thumb.setBackgroundResource(R.drawable.row_bg);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setFocusable(true);
            thumb.setFocusableInTouchMode(true);
            thumb.setClickable(true);
            thumb.setContentDescription(suggestion.category + " wallpaper " + suggestion.id);
            thumb.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    useOnlinePicture(suggestion);
                }
            });
            suggestionsRow.addView(thumb);
            WallpaperOnline.thumbnail(this, suggestion.thumbnail, new WallpaperOnline.Thumb() {
                @Override
                public void onThumb(final Bitmap bitmap) {
                    if (bitmap == null) {
                        return;
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            thumb.setImageBitmap(bitmap);
                        }
                    });
                }
            });
        }
    }

    private void useOnlinePicture(final WallpaperOnline.Suggestion suggestion) {
        Toast.makeText(this, "Downloading wallpaper…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final File file = WallpaperOnline.download(ThemeActivity.this, suggestion);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (file == null) {
                            Toast.makeText(ThemeActivity.this, "Download failed",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        mode = Store.MODE_ONLINE;
                        styleModes();
                        updateModeVisibility();
                        store.setOnlineCategory(suggestion.category);
                        onlineCategory = suggestion.category;
                        styleCategories();
                        store.setCurrentPicture(file.getAbsolutePath(), System.currentTimeMillis());
                        updatePreview();
                        Toast.makeText(ThemeActivity.this,
                                "Wallpaper set. Press Save to keep it.", Toast.LENGTH_LONG).show();
                        android.util.Log.i("DebloatTV",
                                "theme: online wallpaper " + suggestion.id + " -> " + file);
                    }
                });
            }
        }, "dtv-wallpaper-download").start();
    }

    private void useRandomOnline() {
        WallpaperOnline.suggest(onlineCategory, new WallpaperOnline.Callback() {
            @Override
            public void onSuggestions(List<WallpaperOnline.Suggestion> suggestions) {
                if (suggestions.isEmpty()) {
                    return;
                }
                final WallpaperOnline.Suggestion suggestion = suggestions.get(0);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        useOnlinePicture(suggestion);
                    }
                });
            }

            @Override
            public void onError(final String message) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(ThemeActivity.this, message, Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    // ---------------------------------------------------------------- name

    private void buildName(LinearLayout root) {
        Ui.section(this, root, "Your name");
        nameField = new EditText(this);
        nameField.setHint("e.g. Alex");
        nameField.setText(store.name());
        nameField.setTextSize(15);
        nameField.setSingleLine(true);
        nameField.setContentDescription("Name shown in the greeting");
        nameField.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        allowDpadEscape(nameField);
        root.addView(nameField);
    }

    // ---------------------------------------------------------------- weather

    private void buildWeather(LinearLayout root) {
        Ui.section(this, root, "Weather updates");
        weatherStatus = Ui.text(this, root, "", Ui.MUTED, 12);
        LinearLayout row = Ui.row(this, root);
        for (final int minutes : Store.WEATHER_INTERVALS) {
            final TextView chip = Ui.chip(this, row, intervalLabel(minutes),
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            weatherInterval = minutes;
                            styleIntervals();
                            updateWeatherStatus();
                        }
                    });
            chip.setTag(minutes);
            chip.setContentDescription("Weather every " + intervalLabel(minutes));
            intervalChips.add(chip);
        }
        styleIntervals();
        updateWeatherStatus();
    }

    private void styleIntervals() {
        for (TextView chip : intervalChips) {
            Ui.styleChip(chip, ((Integer) chip.getTag()).intValue() == weatherInterval);
        }
    }

    private void updateWeatherStatus() {
        String[] parts = store.weatherText().split("\t");
        String last = "no reading yet";
        if (parts.length >= 4) {
            try {
                long age = System.currentTimeMillis() - Long.parseLong(parts[3]);
                long minutes = age / 60000L;
                last = minutes < 1 ? "updated just now"
                        : (minutes < 60 ? "updated " + minutes + " min ago"
                        : "updated " + (minutes / 60) + " h ago");
            } catch (NumberFormatException ignored) {
            }
        }
        weatherStatus.setText("Refreshes every " + intervalLabel(weatherInterval)
                + " while the home is on screen · " + last + ". Press Save to keep it.");
    }

    private static String intervalLabel(int minutes) {
        if (minutes < 60) {
            return minutes + " min";
        }
        return (minutes / 60) + (minutes == 60 ? " hour" : " hours");
    }

    // ---------------------------------------------------------------- widgets

    private void buildWidgets(LinearLayout root) {
        Ui.section(this, root, "Home widgets");
        Ui.text(this, root, "Choose what the clean home shows. Changes apply immediately.",
                Ui.MUTED, 12);
        addWidget(root, "Clock and date", store.showClock(),
                new Toggle() {
                    @Override
                    public void set(boolean on) {
                        store.setShowClock(on);
                    }
                });
        addWidget(root, "Weather", store.showWeather(), new Toggle() {
            @Override
            public void set(boolean on) {
                store.setShowWeather(on);
            }
        });
        addWidget(root, "IP address", store.showIp(), new Toggle() {
            @Override
            public void set(boolean on) {
                store.setShowIp(on);
            }
        });
        addWidget(root, "Memory usage", store.showMemory(), new Toggle() {
            @Override
            public void set(boolean on) {
                store.setShowMemory(on);
            }
        });
        addWidget(root, "Storage usage", store.showStorage(), new Toggle() {
            @Override
            public void set(boolean on) {
                store.setShowStorage(on);
            }
        });
        addWidget(root, "CPU usage", store.showCpu(), new Toggle() {
            @Override
            public void set(boolean on) {
                store.setShowCpu(on);
            }
        });
        addWidget(root, "Network traffic", store.showNetwork(), new Toggle() {
            @Override
            public void set(boolean on) {
                store.setShowNetwork(on);
            }
        });
        addWidget(root, "Bandwidth now", store.showBandwidth(), new Toggle() {
            @Override
            public void set(boolean on) {
                store.setShowBandwidth(on);
            }
        });
        android.util.Log.i("DebloatTV", "theme: widgets refreshed");
    }

    private interface Toggle {
        void set(boolean on);
    }

    private void addWidget(LinearLayout root, String label, boolean checked, final Toggle toggle) {
        CheckBox box = Ui.check(this, root, label, null, checked);
        box.setContentDescription(label);
        box.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton button, boolean isChecked) {
                toggle.set(isChecked);
            }
        });
    }

    // ---------------------------------------------------------------- wallpaper transparency

    private void buildWallpaperOptions(LinearLayout root) {
        Ui.section(this, root, "Wallpaper transparency");
        Ui.text(this, root,
                "A wallpaper is drawn at full opacity by default. A lower percentage lets the theme "
                        + "colour show through it. The background colour layer sits on top of the "
                        + "picture and keeps text readable; switch it off to see the picture exactly "
                        + "as it is — every panel, tile and card then uses the transparent glass "
                        + "finish instead of a solid colour.",
                Ui.MUTED, 12);
        LinearLayout opacityRow = Ui.row(this, root);
        int[] steps = {100, 90, 75, 50, 25};
        for (final int step : steps) {
            TextView chip = Ui.chip(this, opacityRow, step + "%", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    wallpaperOpacity = step;
                    styleWallpaperChips();
                }
            });
            chip.setTag(step);
            chip.setContentDescription("Wallpaper opacity " + step + " percent");
            opacityChips.add(chip);
        }

        Ui.section(this, root, "Background colour");
        Ui.text(this, root,
                "On: the theme colour is laid over the picture (white frost on a light theme, smoke "
                        + "on a dark one). Off: no colour layer at all, so the picture is untouched.",
                Ui.MUTED, 12);
        LinearLayout scrimRow = Ui.row(this, root);
        addScrim(scrimRow, true, "On");
        addScrim(scrimRow, false, "Off · glass only");
        styleWallpaperChips();
    }

    private void addScrim(LinearLayout row, final boolean enabled, String label) {
        TextView chip = Ui.chip(this, row, label, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                wallpaperScrim = enabled;
                styleWallpaperChips();
            }
        });
        chip.setTag(enabled);
        chip.setContentDescription("Background colour over wallpaper: " + label);
        scrimChips.add(chip);
    }

    private void styleWallpaperChips() {
        for (TextView chip : opacityChips) {
            Ui.styleChip(chip, ((Integer) chip.getTag()) == wallpaperOpacity);
        }
        for (TextView chip : scrimChips) {
            Ui.styleChip(chip, ((Boolean) chip.getTag()) == wallpaperScrim);
        }
    }

    // ---------------------------------------------------------------- glass finish

    private void buildGlass(LinearLayout root) {
        Ui.section(this, root, "Glass finish");
        Ui.text(this, root,
                "Auto follows the background; Smoke keeps dark glass on any wallpaper; Milky is "
                        + "white enamel glass made for a black background. Press Save to keep it.",
                Ui.MUTED, 12);
        LinearLayout row = Ui.row(this, root);
        addGlass(row, ThemeProfile.GLASS_AUTO, "Auto");
        addGlass(row, ThemeProfile.GLASS_SMOKE, "Smoke");
        addGlass(row, ThemeProfile.GLASS_MILK, "Milky");
        styleGlass();
    }

    private void addGlass(LinearLayout row, final String value, String label) {
        TextView chip = Ui.chip(this, row, label, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                glassStyle = value;
                styleGlass();
            }
        });
        chip.setTag(value);
        chip.setContentDescription("Glass: " + label);
        glassChips.add(chip);
    }

    private void styleGlass() {
        for (TextView chip : glassChips) {
            Ui.styleChip(chip, chip.getTag().equals(glassStyle));
        }
    }

    // ---------------------------------------------------------------- profiles

    private void buildProfiles(LinearLayout root) {
        Ui.section(this, root, "Theme profiles");
        Ui.text(this, root,
                "A profile is the whole home look: colours, gradient, background mode, glass finish,"
                        + " widgets and the wallpaper picture. Export writes one .dtvtheme package to "
                        + "/sdcard/DebloatTV/themes; import reads a package copied into that folder.",
                Ui.MUTED, 12);
        profilesBox = new LinearLayout(this);
        profilesBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(profilesBox);

        refreshProfiles();

        LinearLayout row1 = Ui.row(this, root);
        Ui.button(this, row1, "Apply profile", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applySelectedProfile();
            }
        });
        Ui.button(this, row1, "Export profile", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportSelectedProfile();
            }
        });
        Ui.button(this, row1, "Save current", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveCurrentProfile();
            }
        });

        LinearLayout row2 = Ui.row(this, root);
        Ui.button(this, row2, "Import from folder", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseImport();
            }
        });
        Ui.button(this, row2, "Delete profile", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                deleteSelectedProfile();
            }
        });

        profileStatus = Ui.text(this, root, "", Ui.MUTED, 12);
        updateProfileStatus();
    }

    private void refreshProfiles() {
        profiles.clear();
        profiles.addAll(Profiles.all(store));
        if (selectedProfile == null || !containsProfile(selectedProfile.name)) {
            selectedProfile = profiles.get(0);
        }
        profilesBox.removeAllViews();
        for (final ThemeProfile profile : profiles) {
            TextView row = new TextView(this);
            String suffix = profile.builtIn ? "  ·  built in" : "  ·  saved";
            row.setText(profile.name + suffix);
            row.setTextSize(14);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setFocusable(true);
            row.setFocusableInTouchMode(true);
            row.setClickable(true);
            row.setBackgroundResource(R.drawable.chip_bg);
            row.setPadding(Ui.dp(this, 18), Ui.dp(this, 11), Ui.dp(this, 18), Ui.dp(this, 11));
            row.setContentDescription("Theme profile " + profile.name);
            row.setSelected(profile.name.equals(selectedProfile.name));
            row.setTextColor(row.isSelected() ? 0xFF14161C : Ui.ACCENT);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectedProfile = profile;
                    refreshProfiles();
                }
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.bottomMargin = Ui.dp(this, 6);
            profilesBox.addView(row, params);
        }
        updateProfileStatus();
    }

    private boolean containsProfile(String name) {
        for (ThemeProfile profile : profiles) {
            if (profile.name.equals(name)) {
                return true;
            }
        }
        return false;
    }

    private void updateProfileStatus() {
        if (profileStatus == null) {
            return;
        }
        int packages = Profiles.packages().size();
        String selected = selectedProfile == null ? "none" : selectedProfile.name;
        profileStatus.setText("Selected: " + selected + "  ·  " + packages
                + " package(s) in " + Profiles.folder().getAbsolutePath());
    }

    private void applySelectedProfile() {
        if (selectedProfile == null) {
            return;
        }
        Ui.caution(this, "Apply " + selectedProfile.name + "?",
                "This replaces the current colours, wallpaper choice, opacity, glass finish and "
                        + "widget choices with the profile's. A settings backup of the current look "
                        + "is written first, so Settings backup can undo it.",
                "Apply", new Runnable() {
                    @Override
                    public void run() {
                        doApplyProfile();
                    }
                });
    }

    private void doApplyProfile() {
        Backup.safety(store, "profile apply " + selectedProfile.name);
        String issue = Profiles.apply(this, store, selectedProfile);
        if (issue != null) {
            Toast.makeText(this, issue, Toast.LENGTH_LONG).show();
            android.util.Log.i("DebloatTV", "profile: apply issue: " + issue);
            return;
        }
        android.util.Log.i("DebloatTV", "profile: applied " + selectedProfile.name
                + " (glass=" + selectedProfile.glass + ", mode=" + selectedProfile.mode + ")");
        Toast.makeText(this, selectedProfile.name + " applied", Toast.LENGTH_SHORT).show();
        finish();
    }

    private void exportSelectedProfile() {
        if (selectedProfile == null) {
            return;
        }
        String result = Profiles.export(this, store, selectedProfile);
        if (result.startsWith("/")) {
            Toast.makeText(this, "Exported to " + result, Toast.LENGTH_LONG).show();
            profileStatus.setText("Exported: " + result);
        } else {
            Toast.makeText(this, result, Toast.LENGTH_LONG).show();
        }
    }

    private void saveCurrentProfile() {
        ThemeProfile captured = ThemeProfile.capture(store, ThemeProfile.CURRENT_NAME);
        Profiles.save(store, captured);
        selectedProfile = captured;
        refreshProfiles();
        Toast.makeText(this, "Current theme saved as a profile", Toast.LENGTH_SHORT).show();
        android.util.Log.i("DebloatTV", "profile: saved current theme");
    }

    private void deleteSelectedProfile() {
        if (selectedProfile == null) {
            return;
        }
        if (selectedProfile.builtIn || ThemeProfile.CURRENT_NAME.equals(selectedProfile.name)) {
            Toast.makeText(this, "Built-in profiles cannot be deleted", Toast.LENGTH_SHORT).show();
            return;
        }
        Profiles.delete(store, selectedProfile.name);
        selectedProfile = null;
        refreshProfiles();
    }

    private void chooseImport() {
        final List<File> packages = Profiles.packages();
        if (packages.isEmpty()) {
            String where = Profiles.folder().getAbsolutePath();
            profileStatus.setText("No .dtvtheme package in " + where);
            Toast.makeText(this, "Copy a .dtvtheme file into " + where, Toast.LENGTH_LONG).show();
            return;
        }
        String[] names = new String[packages.size()];
        for (int i = 0; i < packages.size(); i++) {
            names[i] = packages.get(i).getName();
        }
        new AlertDialog.Builder(this)
                .setTitle("Import a theme package")
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        importPackage(packages.get(which));
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void importPackage(File file) {
        try {
            ThemeProfile profile = Profiles.read(file);
            Profiles.save(store, profile);
            selectedProfile = profile;
            refreshProfiles();
            profileStatus.setText("Imported " + profile.name + "  ·  press Apply profile");
            android.util.Log.i("DebloatTV", "profile: imported " + profile.name + " from "
                    + file.getName());
        } catch (Exception problem) {
            String message = problem.getMessage() == null
                    ? problem.toString() : problem.getMessage();
            profileStatus.setText("Import failed: " + message);
            Toast.makeText(this, "Import failed: " + message, Toast.LENGTH_LONG).show();
            android.util.Log.i("DebloatTV", "profile: import failed: " + message);
        }
    }

    // ---------------------------------------------------------------- actions

    private void save() {
        Ui.caution(this, "Save this appearance?",
                "This applies the background mode, colours, gradient, glass finish, wallpaper "
                        + "opacity, background colour layer, weather interval and widget choices to "
                        + "the clean home.\n\nA settings backup of the current look is written first, "
                        + "so Settings backup can undo it.",
                "Save", new Runnable() {
                    @Override
                    public void run() {
                        doSave();
                    }
                });
    }

    private void doSave() {
        // Taken before the first write: the backup must hold the state the user arrived with.
        Backup.safety(store, "theme save");
        background = Theme.parse(backgroundHex.getText().toString(), background);
        accent = Theme.parse(accentHex.getText().toString(), accent);
        store.setName(nameField.getText().toString().trim());
        store.setBgColor(background);
        store.setAccentColor(accent);
        store.setGradientStopsRaw(Gradient.format(stops));
        store.setGradientAngle(gradientAngle);
        store.setWeatherIntervalMinutes(weatherInterval);
        store.setRotateMinutes(rotateMinutes);
        store.setRotateOrder(rotateOrder);
        store.setOnlineCategory(onlineCategory);
        store.setWallpaperMode(mode);
        store.setGlassStyle(glassStyle);
        store.setWallpaperOpacity(wallpaperOpacity);
        store.setWallpaperScrim(wallpaperScrim);
        android.util.Log.i("DebloatTV", "theme: saved mode=" + mode
                + " background=" + Theme.hex(background) + " accent=" + Theme.hex(accent)
                + " gradient=" + Gradient.format(stops) + " at " + gradientAngle + "°"
                + " weather every " + weatherInterval + " min"
                + " rotate every " + rotateMinutes + " min " + rotateOrder
                + " online " + onlineCategory);
        Toast.makeText(this, "Home theme saved · previous settings backed up",
                Toast.LENGTH_SHORT).show();
        finish();
    }

    private void resetToDefaults(boolean announce) {
        background = Theme.DEFAULT_BACKGROUND;
        accent = Theme.DEFAULT_ACCENT;
        stops = Gradient.defaults(Theme.DEFAULT_BACKGROUND, 0xFF1B2130);
        gradientAngle = Gradient.DEFAULT_ANGLE;
        selectedStop = 0;
        mode = Store.MODE_COLOUR;
        showHex(true, background);
        showHex(false, accent);
        refreshGradientUi();
        styleModes();
        updateModeVisibility();
        updatePreview();
        if (announce) {
            Toast.makeText(this, "Defaults restored. Press Save to apply.", Toast.LENGTH_LONG).show();
        }
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle("Reset the home screen?")
                .setMessage(                "This undoes every home change: colours, gradient, wallpaper, rotation "
                        + "folder, widget choices and the name. Packages and animations are not touched.\n\n"
                        + "A settings backup is written first, so Settings backup can put this state "
                        + "back.")
                .setPositiveButton("Reset", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        File saved = Backup.safety(store, "home reset");
                        store.resetHome();
                        Wallpapers.clear(ThemeActivity.this);
                        android.util.Log.i("DebloatTV", "backup: safety copy before reset: "
                                + (saved == null ? "FAILED" : saved.getName()));
                        android.util.Log.i("DebloatTV", "theme: home reset to defaults");
                        finish();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /**
     * A focused EditText swallows D-pad up/down on this platform, which would trap a remote in the
     * field. Hand those two keys back to the focus search instead.
     */
    private void allowDpadEscape(final EditText field) {
        field.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, android.view.KeyEvent event) {
                if (event.getAction() != android.view.KeyEvent.ACTION_DOWN) {
                    return false;
                }
                if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN) {
                    View next = v.focusSearch(View.FOCUS_DOWN);
                    return next != null && next.requestFocus();
                }
                if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP) {
                    View previous = v.focusSearch(View.FOCUS_UP);
                    return previous != null && previous.requestFocus();
                }
                return false;
            }
        });
    }
}
