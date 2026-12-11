package ru.denis.dock;

import android.animation.ObjectAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.media.ThumbnailUtils;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * macOS-style home screen for Android TV.
 * Menu bar on top, glass dock at the bottom, animated mountain wallpaper,
 * live video wallpapers and a "picture" mode that leaves only the video on screen.
 */
public class MainActivity extends Activity {

    // Weather location: Vidnoye (Leninsky district, Moscow Oblast).
    private static final double LAT = 55.552;
    private static final double LON = 37.709;
    private static final String CITY = "Видное";

    private static final long IDLE_TO_PICTURE_MS = 5 * 60 * 1000L;
    private static final long IDLE_TO_HIDE_DOCK_MS = 8 * 1000L;

    private static final String PREFS = "dock";
    private static final String KEY_DOCK = "apps_v2";
    private static final String KEY_VIDEO = "video";
    private static final String KEY_SOUND = "picture_sound";
    private static final String KEY_AUTO = "picture_auto";
    static final String NIGHT = "dock:night";

    private static final String[] DEFAULT_DOCK = {
            "com.google.android.youtube.tv", "ru.kinopoisk.tv", "ru.ivi.client", "ru.rutube.app",
            "com.vk.tv", "com.falcofemoralis.hdrezkaapp", NIGHT,
    };
    private static final String[] HIDDEN = {
            "com.cybercat.acbridge", "org.liskovsoft.leankeykeyboard.pro",
            "com.spocky.projengmenu", "dev.vardxn.puretv",
    };

    private static final Locale RU = new Locale("ru");
    private static final int R_LABEL = 0x7f0f0001;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, App> apps = new LinkedHashMap<>();
    private final List<String> dock = new ArrayList<>();
    private final Set<String> downloading = new HashSet<>();

    private FrameLayout root;
    private MountainView mountains;
    private SurfaceView videoView;
    private MediaPlayer player;
    private Surface videoSurface;
    private LinearLayout bar, dockRow;
    private TextView clock, weatherLine;
    private FrameLayout allAppsLayer, wallLayer, editLayer;
    private ListView editList;
    private TextView tooltip;
    private boolean dockHidden = false;
    private boolean swallowUp = false;
    private String wallCat = "Все";
    private BaseAdapter wallAdapter;
    private LinearLayout chipRow;
    private TextView pictureClock;
    private final Map<String, Integer> progress = new HashMap<>();
    private static final Map<String, Drawable> ICON_CACHE = new HashMap<>();
    private GridView grid, wallGrid;
    private TextView pictureHint;
    private long weatherLoadedAt = 0;
    private boolean pictureMode = false;
    private boolean resumed = false;
    private boolean firstShow = true;

    static class App {
        String pkg;
        String label;
        Drawable icon;
    }

    /** One tile in the live-wallpaper gallery. */
    static class Wall {
        int kind; // 0 mountains, 1 video file, 2 catalogue download, 3 sound, 4 auto, 5 start picture
        String title;
        String emoji;
        File file;
        String url;
        String fileName;
        String cat;
        Bitmap thumb;
    }

    private final Runnable idleRunnable = () -> {
        if (resumed && !pictureMode && !overlayOpen() && prefs().getBoolean(KEY_AUTO, true)) enterPicture();
    };

    private final Runnable hideDockRunnable = () -> {
        if (resumed && !pictureMode && !overlayOpen()) hideDock();
    };

    // ================================================================ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        cleanupNon4k();
        loadApps();
        loadDock();
        renderDock();
        tickClock();
        handleVoice(getIntent());
    }

    /** Commands from the voice assistant: switch wallpaper or start picture mode. */
    private void handleVoice(Intent intent) {
        if (intent == null) return;
        if (intent.hasExtra("wall")) {
            String name = intent.getStringExtra("wall");
            intent.removeExtra("wall");
            if (name == null || name.isEmpty()) {
                prefs().edit().putString(KEY_VIDEO, "").apply();
                startVideo();
                return;
            }
            File f = new File(wallDir(), name);
            if (f.exists()) {
                prefs().edit().putString(KEY_VIDEO, f.getAbsolutePath()).apply();
                startVideo();
            } else {
                String[] c = Catalog.byFile(name);
                if (c != null) {
                    Wall w = new Wall();
                    w.kind = 2;
                    w.cat = c[0];
                    w.title = c[1];
                    w.emoji = c[2];
                    w.fileName = c[3];
                    w.url = Catalog.BASE + c[4];
                    download(w);
                }
            }
        }
        if (intent.getBooleanExtra("picture", false)) {
            intent.removeExtra("picture");
            handler.postDelayed(this::enterPicture, 700);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        loadApps();
        loadDock();
        renderDock();
        if (System.currentTimeMillis() - weatherLoadedAt > 20 * 60 * 1000L) loadWeather();
        if (!overlayOpen()) focusDock();
        startVideo();
        mountains.setRunning(true);
        if (firstShow) {
            firstShow = false;
            introAnimation();
        }
        resetIdle();
    }

    @Override
    protected void onPause() {
        resumed = false;
        handler.removeCallbacks(idleRunnable);
        handler.removeCallbacks(hideDockRunnable);
        stopVideo();
        mountains.setRunning(false);
        if (pictureMode) exitPicture(false);
        super.onPause();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (pictureMode) exitPicture(true);
        closeAllApps();
        closeWalls();
        closeEditor();
        showDock();
        handleVoice(intent);
    }

    @Override
    public void onBackPressed() {
        if (editLayer.getVisibility() == View.VISIBLE) closeEditor();
        else if (wallLayer.getVisibility() == View.VISIBLE) closeWalls();
        else if (allAppsLayer.getVisibility() == View.VISIBLE) closeAllApps();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        resetIdle();
        if (pictureMode) {
            if (event.getAction() == KeyEvent.ACTION_UP) exitPicture(true);
            return true;
        }
        if (dockHidden && !overlayOpen() && event.getAction() == KeyEvent.ACTION_DOWN) {
            showDock();
            swallowUp = true;
            return true;
        }
        if (swallowUp && event.getAction() == KeyEvent.ACTION_UP) {
            swallowUp = false;
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        stopVideo();
        super.onDestroy();
    }

    /** Only 4K wallpapers are kept: older Full HD downloads and broken partial files are removed. */
    private void cleanupNon4k() {
        File d = wallDir();
        if (d == null) return;
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName();
            if (n.endsWith(".part") || !n.endsWith("_4k.mp4") || Catalog.byFile(n) == null) {
                if (f.getAbsolutePath().equals(prefs().getString(KEY_VIDEO, ""))) prefs().edit().putString(KEY_VIDEO, "").apply();
                f.delete();
            }
        }
    }

    private void resetIdle() {
        handler.removeCallbacks(idleRunnable);
        handler.removeCallbacks(hideDockRunnable);
        if (resumed) {
            handler.postDelayed(idleRunnable, pictureDelay());
            handler.postDelayed(hideDockRunnable, IDLE_TO_HIDE_DOCK_MS);
        }
    }

    /** With a live video set, the screen becomes a "painting" after one minute; otherwise after five. */
    private long pictureDelay() {
        String p = prefs().getString(KEY_VIDEO, "");
        return !p.isEmpty() && new File(p).exists() ? 60 * 1000L : IDLE_TO_PICTURE_MS;
    }

    private boolean overlayOpen() {
        return allAppsLayer.getVisibility() == View.VISIBLE || wallLayer.getVisibility() == View.VISIBLE
                || editLayer.getVisibility() == View.VISIBLE;
    }

    /** Dock slides down out of sight when the remote is left alone. */
    private void hideDock() {
        if (dockHidden) return;
        dockHidden = true;
        dockRow.animate().translationY(dockRow.getHeight() + dp(16)).setDuration(450)
                .setInterpolator(new DecelerateInterpolator()).start();
        bar.animate().translationY(-bar.getHeight() - dp(4)).setDuration(450)
                .setInterpolator(new DecelerateInterpolator()).start();
        tooltip.animate().alpha(0f).setDuration(200).start();
    }

    private void showDock() {
        if (!dockHidden) return;
        dockHidden = false;
        dockRow.animate().translationY(0).setDuration(380).setInterpolator(new OvershootInterpolator(1.0f))
                .withEndAction(this::magnify).start();
        bar.animate().translationY(0).setDuration(300).setInterpolator(new DecelerateInterpolator()).start();
    }

    // ================================================================ UI

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private TextView text(float sp, int color, String family) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(family, Typeface.NORMAL));
        t.setShadowLayer(dp(6), 0, dp(1), 0x66000000);
        t.setIncludeFontPadding(false);
        return t;
    }

    private TextView barText(boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setTextColor(0xFF1C1C1E);
        t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        t.setSingleLine(true);
        return t;
    }

    private View buildUi() {
        root = new FrameLayout(this);
        root.setClipChildren(false);
        root.setBackgroundColor(Color.TRANSPARENT);

        // Video wallpaper: SurfaceView (hardware overlay) so 4K plays smoothly.
        videoView = new SurfaceView(this);
        videoView.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                videoSurface = holder.getSurface();
                startVideo();
            }

            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
                stopVideo();
                videoSurface = null;
            }
        });
        root.addView(videoView, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

        mountains = new MountainView(this);
        root.addView(mountains, new FrameLayout.LayoutParams(-1, -1));

        // Menu bar
        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(22), 0, dp(22), 0);
        bar.setBackgroundColor(0xD9F4F4F4);
        TextView brand = barText(true);
        brand.setText("Mi TV");
        bar.addView(brand);
        for (String m : new String[]{"Спальня", "Приложения", "Обои", "Настройки"}) {
            TextView t = barText(false);
            t.setText(m);
            t.setPadding(dp(22), 0, 0, 0);
            bar.addView(t);
        }
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        weatherLine = barText(false);
        bar.addView(weatherLine);
        clock = barText(false);
        clock.setPadding(dp(24), 0, 0, 0);
        bar.addView(clock);
        root.addView(bar, new FrameLayout.LayoutParams(-1, dp(34), Gravity.TOP));

        // Dock
        dockRow = new LinearLayout(this);
        dockRow.setOrientation(LinearLayout.HORIZONTAL);
        dockRow.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        dockRow.setClipChildren(false);
        dockRow.setClipToPadding(false);
        dockRow.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable glass = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x99305C78, 0x8C0E3A57});
        glass.setCornerRadii(new float[]{dp(14), dp(14), dp(14), dp(14), 0, 0, 0, 0});
        glass.setStroke(dp(1), 0x50FFFFFF);
        dockRow.setBackground(glass);
        root.addView(dockRow, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));

        // One floating name tooltip above the focused dock icon (macOS style)
        tooltip = new TextView(this);
        tooltip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tooltip.setTextColor(0xFF1C1C1E);
        tooltip.setSingleLine(true);
        tooltip.setPadding(dp(12), dp(4), dp(12), dp(4));
        GradientDrawable tipBg = new GradientDrawable();
        tipBg.setColor(0xEDF2F2F2);
        tipBg.setCornerRadius(dp(7));
        tooltip.setBackground(tipBg);
        tooltip.setAlpha(0f);
        root.addView(tooltip, new FrameLayout.LayoutParams(-2, -2));

        pictureHint = text(16, 0xCCFFFFFF, "sans-serif-light");
        pictureHint.setText("Нажмите любую кнопку, чтобы вернуться");
        pictureHint.setAlpha(0f);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hp.bottomMargin = dp(30);
        root.addView(pictureHint, hp);

        // Apple TV style clock shown in picture mode; it drifts slightly every minute (burn-in care)
        pictureClock = text(64, 0xE6FFFFFF, "sans-serif-thin");
        pictureClock.setShadowLayer(dp(14), 0, dp(2), 0x99000000);
        pictureClock.setAlpha(0f);
        FrameLayout.LayoutParams pcp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        pcp.leftMargin = dp(60);
        pcp.bottomMargin = dp(50);
        root.addView(pictureClock, pcp);

        // Launchpad
        allAppsLayer = overlay("Все приложения");
        grid = overlayGrid(allAppsLayer, 7);
        grid.setOnItemClickListener((p, v, pos, id) -> launch(((App) p.getItemAtPosition(pos)).pkg, v));
        grid.setOnItemLongClickListener((p, v, pos, id) -> {
            showGridMenu((App) p.getItemAtPosition(pos));
            return true;
        });
        root.addView(allAppsLayer, new FrameLayout.LayoutParams(-1, -1));

        // Live wallpapers gallery
        wallLayer = overlay("Живые обои · 4K");
        LinearLayout wcol = (LinearLayout) wallLayer.findViewWithTag("col");
        android.widget.HorizontalScrollView chipScroll = new android.widget.HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setClipToPadding(false);
        chipScroll.setPadding(dp(80), 0, dp(80), dp(14));
        chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        for (String cat : Catalog.CATEGORIES) {
            TextView chip = text(17, Color.WHITE, "sans-serif-medium");
            chip.setText(cat);
            chip.setTag(cat);
            chip.setPadding(dp(18), dp(8), dp(18), dp(8));
            chip.setFocusable(true);
            chip.setShadowLayer(0, 0, 0, 0);
            chip.setOnFocusChangeListener((cv, has) -> {
                if (has && !cat.equals(wallCat)) {
                    wallCat = cat;
                    refreshWalls(0);
                }
                styleChips();
            });
            chip.setOnClickListener(cv -> wallGrid.requestFocus());
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
            clp.rightMargin = dp(10);
            chipRow.addView(chip, clp);
        }
        chipScroll.addView(chipRow);
        wcol.addView(chipScroll, new LinearLayout.LayoutParams(-1, -2));
        wallGrid = overlayGrid(wallLayer, 4);
        wallGrid.setOnItemClickListener((p, v, pos, id) -> onWallClick((Wall) p.getItemAtPosition(pos)));
        wallGrid.setOnItemLongClickListener((p, v, pos, id) -> {
            Wall w = (Wall) p.getItemAtPosition(pos);
            if (w.kind != 1) return false;
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(w.title)
                    .setItems(new String[]{"Удалить ролик с телевизора", "Отмена"}, (d, which) -> {
                        if (which != 0) return;
                        if (w.file.getAbsolutePath().equals(prefs().getString(KEY_VIDEO, ""))) {
                            prefs().edit().putString(KEY_VIDEO, "").apply();
                            startVideo();
                        }
                        w.file.delete();
                        refreshWalls(pos);
                        Toast.makeText(this, "Удалено", Toast.LENGTH_SHORT).show();
                    })
                    .show();
            return true;
        });
        root.addView(wallLayer, new FrameLayout.LayoutParams(-1, -1));

        // Dock editor
        editLayer = overlay("Настроить док");
        LinearLayout ecol = (LinearLayout) editLayer.findViewWithTag("col");
        TextView hint = text(16, 0xB3FFFFFF, "sans-serif");
        hint.setText("OK — добавить или убрать   ·   ◀ ▶ — сдвинуть в доке   ·   Назад — готово");
        hint.setGravity(Gravity.CENTER_HORIZONTAL);
        hint.setPadding(0, 0, 0, dp(18));
        ecol.addView(hint, new LinearLayout.LayoutParams(-1, -2));
        editList = new ListView(this);
        editList.setDivider(null);
        editList.setDividerHeight(dp(4));
        GradientDrawable sel = new GradientDrawable();
        sel.setColor(0x33FFFFFF);
        sel.setCornerRadius(dp(12));
        editList.setSelector(sel);
        editList.setOnItemClickListener((p, v, pos, id) -> toggleInDock((App) p.getItemAtPosition(pos), pos));
        editList.setOnKeyListener((v, keyCode, e) -> {
            if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
            int pos = editList.getSelectedItemPosition();
            if (pos < 0 || pos >= dock.size()) return true;
            int to = keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? pos - 1 : pos + 1;
            if (to < 0 || to >= dock.size()) return true;
            Collections.swap(dock, pos, to);
            saveDock();
            renderDock();
            refreshEditor(to);
            return true;
        });
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(dp(760), -1);
        elp.gravity = Gravity.CENTER_HORIZONTAL;
        elp.bottomMargin = dp(30);
        ecol.addView(editList, elp);
        root.addView(editLayer, new FrameLayout.LayoutParams(-1, -1));

        return root;
    }

    private FrameLayout overlay(String titleText) {
        FrameLayout layer = new FrameLayout(this);
        layer.setBackgroundColor(0xD9061A28);
        layer.setVisibility(View.GONE);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setTag("col");
        TextView title = text(30, Color.WHITE, "sans-serif-light");
        title.setText(titleText);
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        title.setPadding(0, dp(40), 0, dp(24));
        col.addView(title, new LinearLayout.LayoutParams(-1, -2));
        layer.addView(col, new FrameLayout.LayoutParams(-1, -1));
        return layer;
    }

    private GridView overlayGrid(FrameLayout layer, int columns) {
        GridView g = new GridView(this);
        g.setNumColumns(columns);
        g.setVerticalSpacing(dp(22));
        g.setHorizontalSpacing(dp(14));
        g.setPadding(dp(80), dp(10), dp(80), dp(40));
        g.setClipToPadding(false);
        g.setSelector(new GradientDrawable());
        g.setDrawSelectorOnTop(false);
        g.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            View last;

            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (last != null) animateTile(last, false);
                if (view != null) animateTile(view, true);
                last = view;
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
                if (last != null) animateTile(last, false);
                last = null;
            }
        });
        LinearLayout col = (LinearLayout) layer.findViewWithTag("col");
        col.addView(g, new LinearLayout.LayoutParams(-1, -1));
        return g;
    }

    private GradientDrawable tileBg(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(16));
        return g;
    }

    private void roundClip(View v, final float radius) {
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        v.setClipToOutline(true);
    }

    /** Compact dock: never wider than about 60% of the screen. */
    private int iconSize() {
        int n = dock.size() + 3;
        int screen = getResources().getDisplayMetrics().widthPixels;
        int per = (int) (screen * 0.6f) / Math.max(n, 1) - dp(12);
        return Math.max(dp(34), Math.min(dp(54), per));
    }

    private View dockItem(String label, Drawable icon, String glyph, int tileColor, int size) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        item.setClipChildren(false);
        item.setClipToPadding(false);
        item.setFocusable(true);
        item.setFocusableInTouchMode(true);

        item.setTag(R_LABEL, label);

        View tileView;
        if (icon != null) {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(icon);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            tileView = iv;
        } else {
            TextView g = new TextView(this);
            g.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * 0.5f);
            g.setTextColor(Color.WHITE);
            g.setGravity(Gravity.CENTER);
            g.setIncludeFontPadding(false);
            g.setText(glyph);
            GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{lighten(tileColor), tileColor});
            g.setBackground(bg);
            tileView = g;
        }
        tileView.setTag("tile");
        roundClip(tileView, size * 0.22f);
        item.addView(tileView, new LinearLayout.LayoutParams(size, size));

        View dot = new View(this);
        GradientDrawable dg = new GradientDrawable();
        dg.setShape(GradientDrawable.OVAL);
        dg.setColor(0xE6FFFFFF);
        dot.setBackground(dg);
        dot.setAlpha(0f);
        dot.setTag("dot");
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(5), dp(5));
        dlp.topMargin = dp(4);
        item.addView(dot, dlp);

        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-2, -2);
        ilp.setMargins(dp(6), 0, dp(6), 0);
        item.setLayoutParams(ilp);
        item.setOnFocusChangeListener((v, has) -> magnify());
        return item;
    }

    private static int lighten(int c) {
        int r = Math.min(255, ((c >> 16) & 255) + 40), g = Math.min(255, ((c >> 8) & 255) + 40),
                b = Math.min(255, (c & 255) + 40);
        return (c & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    /** macOS magnification with a soft overshoot. */
    private void magnify() {
        int focused = -1;
        for (int i = 0; i < dockRow.getChildCount(); i++) {
            if (dockRow.getChildAt(i).hasFocus() || dockRow.getChildAt(i).isFocused()) focused = i;
        }
        for (int i = 0; i < dockRow.getChildCount(); i++) {
            View c = dockRow.getChildAt(i);
            if (!c.isFocusable()) continue;
            int d = focused < 0 ? 99 : Math.abs(i - focused);
            float s = d == 0 ? 1.55f : d == 1 ? 1.25f : d == 2 ? 1.08f : 1f;
            float ty = d == 0 ? -dp(12) : d == 1 ? -dp(5) : d == 2 ? -dp(1) : 0;
            c.setPivotX(c.getWidth() / 2f);
            c.setPivotY(c.getHeight());
            c.animate().scaleX(s).scaleY(s).translationY(ty).setDuration(220)
                    .setInterpolator(new OvershootInterpolator(1.4f)).start();
            View dot = c.findViewWithTag("dot");
            if (dot != null) dot.animate().alpha(d == 0 ? 1f : 0f).setDuration(140).start();
        }
        placeTooltip(focused);
    }

    /** Positions the single name tooltip above the focused, magnified icon. */
    private void placeTooltip(int focused) {
        if (focused < 0 || dockHidden || overlayOpen() || pictureMode) {
            tooltip.animate().alpha(0f).setDuration(120).start();
            return;
        }
        View c = dockRow.getChildAt(focused);
        Object label = c.getTag(R_LABEL);
        tooltip.setText(label == null ? "" : label.toString());
        tooltip.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        float cx = dockRow.getLeft() + c.getLeft() + c.getWidth() / 2f;
        float top = dockRow.getTop() + c.getTop() + c.getHeight() - c.getHeight() * 1.55f - dp(12);
        tooltip.setX(cx - tooltip.getMeasuredWidth() / 2f);
        tooltip.animate().alpha(1f).y(top - tooltip.getMeasuredHeight() - dp(8)).setDuration(160).start();
    }

    private void animateTile(View v, boolean on) {
        float s = on ? 1.12f : 1f;
        v.animate().scaleX(s).scaleY(s).setDuration(180).setInterpolator(new OvershootInterpolator(2f)).start();
        v.setAlpha(on ? 1f : 0.8f);
    }

    /** Menu bar slides down, dock rises, icons pop in one after another. */
    private void introAnimation() {
        bar.setTranslationY(-dp(40));
        bar.animate().translationY(0).setDuration(500).setStartDelay(150)
                .setInterpolator(new DecelerateInterpolator()).start();
        dockRow.setTranslationY(dp(180));
        dockRow.animate().translationY(0).setDuration(650).setStartDelay(250)
                .setInterpolator(new OvershootInterpolator(0.9f)).start();
        for (int i = 0; i < dockRow.getChildCount(); i++) {
            View tile = dockRow.getChildAt(i).findViewWithTag("tile");
            if (tile == null) continue;
            tile.setScaleX(0.2f);
            tile.setScaleY(0.2f);
            tile.setAlpha(0f);
            tile.animate().scaleX(1f).scaleY(1f).alpha(1f).setStartDelay(450 + i * 45L).setDuration(380)
                    .setInterpolator(new OvershootInterpolator(2.2f)).start();
        }
    }

    private void renderDock() {
        View focusedChild = dockRow.getFocusedChild();
        int focusedIndex = focusedChild == null ? -1 : dockRow.indexOfChild(focusedChild);
        dockRow.removeAllViews();
        int size = iconSize();

        for (String pkg : dock) {
            App a = apps.get(pkg);
            if (a == null) continue;
            View item = dockItem(a.label, a.icon, null, 0, size);
            item.setOnClickListener(v -> launch(pkg, v));
            item.setOnLongClickListener(v -> {
                showDockMenu(pkg);
                return true;
            });
            item.setOnKeyListener(this::dockKey);
            dockRow.addView(item);
        }

        View sep = new View(this);
        sep.setBackgroundColor(0x66FFFFFF);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(1), size);
        sp.setMargins(dp(10), 0, dp(10), dp(9));
        sep.setLayoutParams(sp);
        sep.setFocusable(false);
        dockRow.addView(sep);

        addSystemItem("Живые обои", IconFactory.wallpapers(this), size, this::openWalls);
        addSystemItem("Все приложения", IconFactory.allApps(this), size, this::openAllApps);
        addSystemItem("Настройки", IconFactory.settings(this), size, this::settingsMenu);

        if (focusedIndex >= 0) {
            int i = Math.min(focusedIndex, dockRow.getChildCount() - 1);
            View c = dockRow.getChildAt(i);
            if (!c.isFocusable() && i > 0) c = dockRow.getChildAt(i - 1);
            c.requestFocus();
        }
        dockRow.post(this::magnify);
    }

    private void addSystemItem(String label, Drawable icon, int size, Runnable action) {
        View v = dockItem(label, icon, null, 0, size);
        v.setOnClickListener(x -> {
            bounce(x);
            handler.postDelayed(action, 180);
        });
        v.setOnKeyListener(this::dockKey);
        dockRow.addView(v);
    }

    private boolean dockKey(View v, int keyCode, KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            openAllApps();
            return true;
        }
        return keyCode == KeyEvent.KEYCODE_DPAD_UP;
    }

    private void focusDock() {
        dockRow.post(() -> {
            if (dockRow.getFocusedChild() == null && dockRow.getChildCount() > 0) dockRow.getChildAt(0).requestFocus();
            magnify();
        });
    }

    /** macOS-style launch bounce. */
    private void bounce(View item) {
        View tile = item == null ? null : item.findViewWithTag("tile");
        if (tile == null) return;
        ObjectAnimator a = ObjectAnimator.ofFloat(tile, "translationY", 0, -dp(26), 0, -dp(12), 0);
        a.setDuration(700);
        a.setInterpolator(new DecelerateInterpolator());
        a.start();
    }

    // ================================================================ overlays

    private void showOverlay(FrameLayout layer, android.widget.AbsListView g) {
        layer.setVisibility(View.VISIBLE);
        layer.setAlpha(0f);
        layer.animate().alpha(1f).setDuration(220).start();
        g.setScaleX(1.15f);
        g.setScaleY(1.15f);
        g.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(new DecelerateInterpolator()).start();
        dockRow.animate().alpha(0f).setDuration(200).start();
        tooltip.animate().alpha(0f).setDuration(120).start();
        showDock();
        g.requestFocus();
        if (g instanceof GridView) ((GridView) g).setSelection(0);
    }

    private void hideOverlay(FrameLayout layer, android.widget.AbsListView g) {
        if (layer.getVisibility() != View.VISIBLE) return;
        g.animate().scaleX(1.12f).scaleY(1.12f).setDuration(200).start();
        layer.animate().alpha(0f).setDuration(200).withEndAction(() -> {
            layer.setVisibility(View.GONE);
            g.setScaleX(1f);
            g.setScaleY(1f);
            magnify();
        }).start();
        dockRow.animate().alpha(1f).setDuration(250).start();
        focusDock();
    }

    private void openAllApps() {
        final List<App> list = new ArrayList<>(apps.values());
        grid.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return list.size(); }
            @Override public Object getItem(int i) { return list.get(i); }
            @Override public long getItemId(int i) { return i; }

            @Override
            public View getView(int i, View convert, ViewGroup parent) {
                App a = list.get(i);
                LinearLayout cell = new LinearLayout(MainActivity.this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(0, dp(10), 0, dp(10));
                cell.setAlpha(0.8f);
                ImageView iv = new ImageView(MainActivity.this);
                iv.setImageDrawable(a.icon);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setTag("tile");
                roundClip(iv, dp(18));
                cell.addView(iv, new LinearLayout.LayoutParams(dp(84), dp(84)));
                TextView t = text(15, Color.WHITE, "sans-serif");
                t.setText(a.label);
                t.setSingleLine(true);
                t.setEllipsize(TextUtils.TruncateAt.END);
                t.setGravity(Gravity.CENTER);
                t.setPadding(dp(4), dp(10), dp(4), 0);
                cell.addView(t, new LinearLayout.LayoutParams(-1, -2));
                return cell;
            }
        });
        showOverlay(allAppsLayer, grid);
    }

    private void closeAllApps() {
        hideOverlay(allAppsLayer, grid);
    }

    // ================================================================ settings & dock editor

    private void settingsMenu() {
        int alarm = getSharedPreferences(NightActivity.PREFS, MODE_PRIVATE).getInt(NightActivity.KEY_SUNRISE, -1);
        boolean smart = getSharedPreferences("screen", MODE_PRIVATE).getBoolean("smart_sleep", true);
        String[] items = {
                "Настройки телевизора",
                "Настроить док",
                "Живые обои и картина",
                "⏰  Будильник-рассвет: " + (alarm < 0 ? "выкл" : String.format(Locale.US, "%02d:%02d", alarm / 60, alarm % 60)),
                "😴  Умный сон: " + (smart ? "вкл" : "выкл"),
                "📱  Пульт в телефоне",
        };
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Настройки")
                .setItems(items, (d, which) -> {
                    if (which == 0) openSettings();
                    else if (which == 1) openEditor();
                    else if (which == 2) openWalls();
                    else if (which == 3) sunriseMenu();
                    else if (which == 4) {
                        getSharedPreferences("screen", MODE_PRIVATE).edit().putBoolean("smart_sleep", !smart).apply();
                        Toast.makeText(this, !smart ? "Умный сон включён: после 22:00, если 30 минут не нажимать кнопки во время фильма, звук плавно стихнет и включатся ночные часы"
                                : "Умный сон выключен", Toast.LENGTH_LONG).show();
                    } else phoneRemoteInfo();
                })
                .show();
    }

    private void sunriseMenu() {
        final List<Integer> values = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        values.add(-1);
        labels.add("Выключен");
        for (int m = 5 * 60; m <= 10 * 60; m += 15) {
            values.add(m);
            labels.add(String.format(Locale.US, "%02d:%02d", m / 60, m % 60));
        }
        int cur = getSharedPreferences(NightActivity.PREFS, MODE_PRIVATE).getInt(NightActivity.KEY_SUNRISE, -1);
        int checked = Math.max(0, values.indexOf(cur));
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Будильник-рассвет")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (d, which) -> {
                    int v = values.get(which);
                    getSharedPreferences(NightActivity.PREFS, MODE_PRIVATE).edit().putInt(NightActivity.KEY_SUNRISE, v).apply();
                    d.dismiss();
                    Toast.makeText(this, v < 0 ? "Будильник выключен"
                            : "Вечером включите «Ночь». За 30 минут до " + labels.get(which)
                            + " экран начнёт светлеть, как рассвет, а в " + labels.get(which) + " — доброе утро и мягкие колокольчики",
                            Toast.LENGTH_LONG).show();
                })
                .show();
    }

    private void phoneRemoteInfo() {
        String url = "http://" + HomeServer.address() + ":" + HomeServer.PORT;
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Пульт в телефоне")
                .setMessage("Откройте на телефоне (в той же Wi-Fi сети):\n\n" + url
                        + "\n\nНа iPhone: Поделиться → «На экран Домой» — появится иконка пульта, как приложение."
                        + "\n\nМожно отправлять ссылки с YouTube прямо на телевизор.")
                .setPositiveButton("OK", null)
                .show();
    }

    private List<App> editorItems() {
        List<App> list = new ArrayList<>();
        for (String p : dock) if (apps.containsKey(p)) list.add(apps.get(p));
        for (App a : apps.values()) if (!dock.contains(a.pkg)) list.add(a);
        // keep dock indexes aligned with list rows: drop dock entries for apps that are gone
        List<String> alive = new ArrayList<>();
        for (String p : dock) if (apps.containsKey(p)) alive.add(p);
        if (alive.size() != dock.size()) {
            dock.clear();
            dock.addAll(alive);
            saveDock();
        }
        return list;
    }

    private void openEditor() {
        refreshEditor(0);
        showOverlay(editLayer, editList);
        editList.post(() -> editList.setSelection(0));
    }

    private void closeEditor() {
        hideOverlay(editLayer, editList);
    }

    private void refreshEditor(int select) {
        final List<App> list = editorItems();
        editList.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return list.size(); }
            @Override public Object getItem(int i) { return list.get(i); }
            @Override public long getItemId(int i) { return i; }

            @Override
            public View getView(int i, View convert, ViewGroup parent) {
                App a = list.get(i);
                int idx = dock.indexOf(a.pkg);
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(16), dp(8), dp(16), dp(8));
                ImageView iv = new ImageView(MainActivity.this);
                iv.setImageDrawable(a.icon);
                roundClip(iv, dp(10));
                row.addView(iv, new LinearLayout.LayoutParams(dp(48), dp(48)));
                TextView name = text(20, Color.WHITE, "sans-serif");
                name.setText(a.label);
                name.setPadding(dp(18), 0, 0, 0);
                row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
                TextView st = text(16, idx >= 0 ? 0xFF7CD992 : 0x80FFFFFF, "sans-serif-medium");
                st.setText(idx >= 0 ? "✓ В доке  #" + (idx + 1) : "Не в доке");
                row.addView(st);
                return row;
            }
        });
        final int s = Math.max(0, Math.min(select, list.size() - 1));
        editList.post(() -> {
            editList.requestFocus();
            editList.setSelection(s);
        });
    }

    private void toggleInDock(App a, int pos) {
        int idx = dock.indexOf(a.pkg);
        if (idx >= 0) {
            dock.remove(idx);
        } else {
            dock.add(a.pkg);
        }
        saveDock();
        renderDock();
        int newPos = idx >= 0 ? pos : dock.size() - 1;
        refreshEditor(newPos);
    }

    // ================================================================ live wallpapers

    private File wallDir() {
        File d = getExternalFilesDir("wallpapers");
        if (d != null && !d.exists()) d.mkdirs();
        return d;
    }

    /** Videos the user copies to Movies/LiveWallpapers are picked up too. */
    private File userDir() {
        return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "LiveWallpapers");
    }

    private List<File> videoFiles() {
        List<File> out = new ArrayList<>();
        for (File d : new File[]{wallDir(), userDir()}) {
            if (d == null) continue;
            File[] fs = d.listFiles();
            if (fs == null) continue;
            for (File f : fs) {
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (f.isFile() && (n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".webm") || n.endsWith(".mov")))
                    out.add(f);
            }
        }
        Collections.sort(out, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        return out;
    }

    private String titleFor(File f) {
        String[] c = Catalog.byFile(f.getName());
        if (c != null) return c[2] + "  " + c[1];
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    private List<Wall> buildWalls() {
        List<Wall> all = new ArrayList<>();
        Wall pic = new Wall();
        pic.kind = 5;
        pic.cat = "*";
        pic.title = "Включить картину";
        pic.emoji = "🖼️";
        all.add(pic);
        Wall m = new Wall();
        m.kind = 0;
        m.cat = "*";
        m.title = "Горы (без видео)";
        m.emoji = "⛰️";
        all.add(m);
        Set<String> have = new HashSet<>();
        List<Wall> videos = new ArrayList<>();
        for (File f : videoFiles()) {
            Wall w = new Wall();
            w.kind = 1;
            w.file = f;
            w.title = titleFor(f);
            String[] c = Catalog.byFile(f.getName());
            w.cat = c != null ? c[0] : "Свои";
            have.add(f.getName());
            videos.add(w);
        }
        for (String[] c : Catalog.ITEMS) {
            if (have.contains(c[3])) {
                for (Wall w : videos) if (w.file.getName().equals(c[3])) all.add(w);
                continue;
            }
            Wall w = new Wall();
            w.kind = 2;
            w.cat = c[0];
            w.title = c[1];
            w.emoji = c[2];
            w.fileName = c[3];
            w.url = Catalog.BASE + c[4];
            all.add(w);
        }
        for (Wall w : videos) if ("Свои".equals(w.cat)) all.add(w);
        Wall s = new Wall();
        s.kind = 3;
        s.cat = "*";
        s.emoji = prefs().getBoolean(KEY_SOUND, true) ? "🔊" : "🔇";
        s.title = prefs().getBoolean(KEY_SOUND, true) ? "Звук в картине: вкл" : "Звук в картине: выкл";
        all.add(s);
        Wall a = new Wall();
        a.kind = 4;
        a.cat = "*";
        a.emoji = "⏱️";
        a.title = prefs().getBoolean(KEY_AUTO, true) ? "Авто-картина: вкл (1 мин с видео)" : "Авто-картина: выкл";
        all.add(a);

        if ("Все".equals(wallCat)) return all;
        List<Wall> out = new ArrayList<>();
        for (Wall w : all) {
            if ("Загруженные".equals(wallCat) ? w.kind == 1 : wallCat.equals(w.cat)) out.add(w);
        }
        return out;
    }

    private void styleChips() {
        if (chipRow == null) return;
        for (int i = 0; i < chipRow.getChildCount(); i++) {
            TextView c = (TextView) chipRow.getChildAt(i);
            boolean sel = wallCat.equals(c.getTag());
            boolean foc = c.isFocused();
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(18));
            g.setColor(sel ? 0xFFF2F2F7 : foc ? 0x55FFFFFF : 0x22FFFFFF);
            c.setBackground(g);
            c.setTextColor(sel ? 0xFF1C1C1E : Color.WHITE);
            c.animate().scaleX(foc ? 1.1f : 1f).scaleY(foc ? 1.1f : 1f).setDuration(150).start();
        }
    }

    private int downloadedCount() {
        int n = 0;
        for (File f : videoFiles()) n++;
        return n;
    }

    private void openWalls() {
        wallCat = "Все";
        styleChips();
        refreshWalls(0);
        showOverlay(wallLayer, wallGrid);
        Toast.makeText(this, "Загружено роликов: " + downloadedCount() + " из " + Catalog.ITEMS.length
                + "  ·  ▲ — категории", Toast.LENGTH_LONG).show();
    }

    private void closeWalls() {
        hideOverlay(wallLayer, wallGrid);
    }

    private void refreshWalls(int select) {
        final List<Wall> list = buildWalls();
        final String current = prefs().getString(KEY_VIDEO, "");
        wallAdapter = new BaseAdapter() {
            @Override public int getCount() { return list.size(); }
            @Override public Object getItem(int i) { return list.get(i); }
            @Override public long getItemId(int i) { return i; }

            @Override
            public View getView(int i, View convert, ViewGroup parent) {
                Wall w = list.get(i);
                LinearLayout cell = new LinearLayout(MainActivity.this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(0, dp(8), 0, dp(8));
                cell.setAlpha(0.8f);
                FrameLayout frame = new FrameLayout(MainActivity.this);
                boolean selected = (w.kind == 0 && current.isEmpty())
                        || (w.kind == 1 && w.file.getAbsolutePath().equals(current));
                GradientDrawable bg = tileBg(w.kind == 2 ? 0x33FFFFFF : 0x4D000000);
                if (selected) bg.setStroke(dp(3), 0xFF4DA3FF);
                frame.setBackground(bg);
                roundClip(frame, dp(16));
                if (w.kind == 1) {
                    ImageView iv = new ImageView(MainActivity.this);
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    frame.addView(iv, new FrameLayout.LayoutParams(-1, -1));
                    loadThumb(w, iv);
                } else {
                    TextView e = new TextView(MainActivity.this);
                    e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 46);
                    e.setGravity(Gravity.CENTER);
                    e.setText(w.emoji);
                    frame.addView(e, new FrameLayout.LayoutParams(-1, -1));
                }
                if (w.kind == 1 || w.kind == 2) {
                    // status badge: what is on the TV and what is not
                    TextView tag = text(13, Color.WHITE, "sans-serif-medium");
                    tag.setShadowLayer(0, 0, 0, 0);
                    int pillColor;
                    if (w.kind == 1 && selected) {
                        tag.setText("▶  Сейчас на экране");
                        pillColor = 0xE60A84FF;
                    } else if (w.kind == 1) {
                        tag.setText("✓  Загружено");
                        pillColor = 0xE628A745;
                    } else if (downloading.contains(w.fileName)) {
                        Integer pr = progress.get(w.fileName);
                        tag.setText(pr == null || pr < 0 ? "⏳  Загрузка…" : "⏳  Загрузка " + pr + "%");
                        pillColor = 0xE6FF9F0A;
                    } else {
                        tag.setText("⬇  Скачать");
                        pillColor = 0xB3000000;
                    }
                    tag.setPadding(dp(10), dp(4), dp(10), dp(4));
                    GradientDrawable pill = new GradientDrawable();
                    pill.setColor(pillColor);
                    pill.setCornerRadius(dp(10));
                    tag.setBackground(pill);
                    FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
                    tp.setMargins(dp(8), dp(8), 0, 0);
                    frame.addView(tag, tp);

                    TextView q = text(12, Color.WHITE, "sans-serif-medium");
                    q.setShadowLayer(0, 0, 0, 0);
                    q.setText("4K");
                    q.setPadding(dp(8), dp(3), dp(8), dp(3));
                    GradientDrawable qb = new GradientDrawable();
                    qb.setColor(0x99000000);
                    qb.setStroke(dp(1), 0x99FFFFFF);
                    qb.setCornerRadius(dp(6));
                    q.setBackground(qb);
                    FrameLayout.LayoutParams qp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
                    qp.setMargins(0, 0, dp(8), dp(8));
                    frame.addView(q, qp);
                    if (w.kind == 2) frame.setAlpha(downloading.contains(w.fileName) ? 1f : 0.75f);
                }
                cell.addView(frame, new LinearLayout.LayoutParams(dp(280), dp(158)));
                TextView t = text(16, Color.WHITE, "sans-serif");
                t.setText(w.kind == 2 ? w.emoji + "  " + w.title : w.title);
                t.setSingleLine(true);
                t.setEllipsize(TextUtils.TruncateAt.END);
                t.setGravity(Gravity.CENTER);
                t.setPadding(dp(4), dp(10), dp(4), 0);
                cell.addView(t, new LinearLayout.LayoutParams(-1, -2));
                return cell;
            }
        };
        wallGrid.setAdapter(wallAdapter);
        wallGrid.setSelection(Math.max(0, Math.min(select, list.size() - 1)));
    }

    private void loadThumb(Wall w, ImageView iv) {
        if (w.thumb != null) {
            iv.setImageBitmap(w.thumb);
            return;
        }
        new Thread(() -> {
            Bitmap b = null;
            try {
                b = ThumbnailUtils.createVideoThumbnail(w.file.getAbsolutePath(), MediaStore.Images.Thumbnails.MINI_KIND);
            } catch (Exception ignored) {
            }
            final Bitmap fb = b;
            w.thumb = fb;
            handler.post(() -> {
                if (fb != null) iv.setImageBitmap(fb);
            });
        }).start();
    }

    private void onWallClick(Wall w) {
        int pos = wallGrid.getSelectedItemPosition();
        switch (w.kind) {
            case 0:
                prefs().edit().putString(KEY_VIDEO, "").apply();
                startVideo();
                refreshWalls(pos);
                break;
            case 1:
                prefs().edit().putString(KEY_VIDEO, w.file.getAbsolutePath()).apply();
                startVideo();
                refreshWalls(pos);
                Toast.makeText(this, "Обои: " + w.title, Toast.LENGTH_SHORT).show();
                break;
            case 2:
                download(w);
                refreshWalls(pos);
                break;
            case 3:
                prefs().edit().putBoolean(KEY_SOUND, !prefs().getBoolean(KEY_SOUND, true)).apply();
                refreshWalls(pos);
                break;
            case 4:
                prefs().edit().putBoolean(KEY_AUTO, !prefs().getBoolean(KEY_AUTO, true)).apply();
                refreshWalls(pos);
                resetIdle();
                break;
            case 5:
                closeWalls();
                handler.postDelayed(this::enterPicture, 250);
                break;
        }
    }

    private void download(Wall w) {
        if (downloading.contains(w.fileName)) return;
        downloading.add(w.fileName);
        Toast.makeText(this, "Скачиваю «" + w.title + "»…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            File dir = wallDir();
            File part = new File(dir, w.fileName + ".part");
            File done = new File(dir, w.fileName);
            boolean ok = false;
            try {
                String u = w.url;
                HttpURLConnection c = null;
                for (int i = 0; i < 5; i++) {
                    c = (HttpURLConnection) new URL(u).openConnection();
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(10000);
                    c.setReadTimeout(20000);
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 11) DockTV");
                    int code = c.getResponseCode();
                    if (code >= 300 && code < 400) {
                        u = new URL(new URL(u), c.getHeaderField("Location")).toString();
                        c.disconnect();
                        continue;
                    }
                    break;
                }
                long total = c.getContentLengthLong();
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[128 * 1024];
                    int n;
                    long got = 0, lastUi = 0;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        got += n;
                        long now = SystemClock.uptimeMillis();
                        if (total > 0 && now - lastUi > 1000) {
                            lastUi = now;
                            final int pct = (int) (got * 100 / total);
                            handler.post(() -> {
                                progress.put(w.fileName, pct);
                                if (wallAdapter != null && wallLayer.getVisibility() == View.VISIBLE)
                                    wallAdapter.notifyDataSetChanged();
                            });
                        }
                    }
                }
                ok = part.length() > 100_000 && part.renameTo(done);
            } catch (Exception ignored) {
            }
            if (!ok) part.delete();
            final boolean fok = ok;
            handler.post(() -> {
                downloading.remove(w.fileName);
                progress.remove(w.fileName);
                if (fok) {
                    prefs().edit().putString(KEY_VIDEO, done.getAbsolutePath()).apply();
                    startVideo();
                    Toast.makeText(this, "Готово: «" + w.title + "»", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "Не удалось скачать «" + w.title + "»", Toast.LENGTH_LONG).show();
                }
                if (wallLayer.getVisibility() == View.VISIBLE) refreshWalls(wallGrid.getSelectedItemPosition());
            });
        }).start();
    }

    // ================================================================ video playback

    private void startVideo() {
        stopVideo();
        String path = prefs().getString(KEY_VIDEO, "");
        if (path.isEmpty() || !new File(path).exists() || videoSurface == null || !resumed) {
            mountains.setRunning(resumed);
            mountains.animate().alpha(1f).setDuration(500).start();
            return;
        }
        try {
            player = new MediaPlayer();
            player.setDataSource(path);
            player.setSurface(videoSurface);
            player.setLooping(true);
            applyVolume();
            player.setOnVideoSizeChangedListener((mp, w, h) -> fitVideo());
            player.setOnPreparedListener(mp -> {
                mp.start();
                fitVideo();
                mountains.animate().alpha(0f).setDuration(900).withEndAction(() -> mountains.setRunning(false)).start();
            });
            player.setOnErrorListener((mp, what, extra) -> {
                stopVideo();
                mountains.setAlpha(1f);
                mountains.setRunning(true);
                return true;
            });
            player.prepareAsync();
        } catch (Exception e) {
            stopVideo();
        }
    }

    private void stopVideo() {
        if (player != null) {
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
    }

    private android.animation.ValueAnimator volumeAnim;

    /** Sound only in picture mode, gently faded in over a few seconds. */
    private void applyVolume() {
        if (player == null) return;
        if (volumeAnim != null) volumeAnim.cancel();
        boolean on = pictureMode && prefs().getBoolean(KEY_SOUND, true);
        if (!on) {
            player.setVolume(0f, 0f);
            return;
        }
        final MediaPlayer mp = player;
        volumeAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        volumeAnim.setDuration(5000);
        volumeAnim.addUpdateListener(an -> {
            float v = (float) an.getAnimatedValue();
            try {
                if (mp == player) mp.setVolume(v, v);
            } catch (Exception ignored) {
            }
        });
        volumeAnim.start();
    }

    /** Centre-crop the video to fill the screen (the SurfaceView is sized past the edges). */
    private void fitVideo() {
        if (player == null) return;
        int vw = player.getVideoWidth(), vh = player.getVideoHeight();
        int w = root.getWidth(), h = root.getHeight();
        if (vw <= 0 || vh <= 0 || w <= 0 || h <= 0) return;
        float scale = Math.max(w / (float) vw, h / (float) vh);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Math.round(vw * scale), Math.round(vh * scale), Gravity.CENTER);
        videoView.setLayoutParams(lp);
    }

    // ================================================================ picture mode

    private void enterPicture() {
        if (pictureMode) return;
        if (overlayOpen()) {
            closeAllApps();
            closeWalls();
        }
        pictureMode = true;
        tooltip.animate().alpha(0f).setDuration(200).start();
        bar.animate().translationY(-dp(40)).alpha(0f).setDuration(600).start();
        dockRow.animate().translationY(dp(200)).alpha(0f).setDuration(700)
                .setInterpolator(new DecelerateInterpolator()).start();
        pictureHint.animate().alpha(1f).setDuration(600).withEndAction(() ->
                pictureHint.animate().alpha(0f).setStartDelay(2500).setDuration(1200).start()).start();
        updatePictureClock();
        pictureClock.animate().alpha(1f).setStartDelay(1500).setDuration(1500).start();
        applyVolume();
    }

    private void exitPicture(boolean animate) {
        if (!pictureMode) return;
        pictureMode = false;
        dockHidden = false;
        long d = animate ? 450 : 0;
        bar.animate().translationY(0).alpha(1f).setStartDelay(0).setDuration(d).start();
        dockRow.animate().translationY(0).alpha(1f).setStartDelay(0).setDuration(d)
                .setInterpolator(new OvershootInterpolator(0.9f)).start();
        pictureHint.animate().cancel();
        pictureHint.setAlpha(0f);
        pictureClock.animate().cancel();
        pictureClock.animate().alpha(0f).setStartDelay(0).setDuration(250).start();
        applyVolume();
        focusDock();
    }

    // ================================================================ menus

    private void showDockMenu(String pkg) {
        String[] items = {"Сдвинуть влево", "Сдвинуть вправо", "Убрать из дока"};
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(label(pkg))
                .setItems(items, (d, which) -> {
                    int i = dock.indexOf(pkg);
                    if (i < 0) return;
                    if (which == 0 && i > 0) Collections.swap(dock, i, i - 1);
                    if (which == 1 && i < dock.size() - 1) Collections.swap(dock, i, i + 1);
                    if (which == 2) dock.remove(i);
                    saveDock();
                    renderDock();
                    int ni = which == 0 ? Math.max(0, i - 1) : which == 1 ? Math.min(dock.size() - 1, i + 1) : i;
                    if (dockRow.getChildCount() > 0) {
                        View c = dockRow.getChildAt(Math.max(0, Math.min(ni, dockRow.getChildCount() - 1)));
                        if (c.isFocusable()) c.requestFocus();
                    }
                })
                .show();
    }

    private void showGridMenu(App a) {
        boolean inDock = dock.contains(a.pkg);
        String[] items = {inDock ? "Убрать из дока" : "Добавить в док", "Открыть"};
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(a.label)
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        if (inDock) dock.remove(a.pkg);
                        else dock.add(a.pkg);
                        saveDock();
                        renderDock();
                        Toast.makeText(this, inDock ? "Убрано из дока" : "Добавлено в док", Toast.LENGTH_SHORT).show();
                    } else {
                        launch(a.pkg, null);
                    }
                })
                .show();
    }

    // ================================================================ apps

    private void loadApps() {
        PackageManager pm = getPackageManager();
        Map<String, App> found = new HashMap<>();
        for (String cat : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            List<ResolveInfo> list = pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(cat), 0);
            for (ResolveInfo ri : list) {
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(getPackageName()) || found.containsKey(pkg)) continue;
                boolean hidden = false;
                for (String h : HIDDEN) if (h.equals(pkg)) hidden = true;
                if (hidden) continue;
                App a = new App();
                a.pkg = pkg;
                a.label = String.valueOf(ri.loadLabel(pm));
                Drawable cached = ICON_CACHE.get(pkg);
                if (cached == null) {
                    cached = IconFactory.appIcon(this, ri);
                    if (cached == null) cached = ri.loadIcon(pm);
                    ICON_CACHE.put(pkg, cached);
                }
                a.icon = cached;
                found.put(pkg, a);
            }
        }
        List<App> sorted = new ArrayList<>(found.values());
        Collections.sort(sorted, (x, y) -> x.label.compareToIgnoreCase(y.label));
        apps.clear();
        App night = new App();
        night.pkg = NIGHT;
        night.label = "Ночь";
        night.icon = IconFactory.night(this);
        apps.put(NIGHT, night);
        for (App a : sorted) apps.put(a.pkg, a);
    }

    private String label(String pkg) {
        App a = apps.get(pkg);
        return a == null ? pkg : a.label;
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private void loadDock() {
        dock.clear();
        String saved = prefs().getString(KEY_DOCK, null);
        if (saved == null) {
            for (String p : DEFAULT_DOCK) if (apps.containsKey(p)) dock.add(p);
            saveDock();
        } else if (!saved.isEmpty()) {
            for (String p : saved.split(",")) if (!p.isEmpty()) dock.add(p);
        }
        if (!prefs().getBoolean("music_added", false) && apps.containsKey("ru.yandex.music")) {
            int k = dock.indexOf("ru.kinopoisk.tv");
            if (!dock.contains("ru.yandex.music")) dock.add(k >= 0 ? k + 1 : dock.size(), "ru.yandex.music");
            prefs().edit().putBoolean("music_added", true).apply();
            saveDock();
        }
        if (!prefs().getBoolean("night_added", false)) {
            int z = dock.indexOf("mobi.zona");
            if (z >= 0) dock.set(z, NIGHT);
            else if (!dock.contains(NIGHT)) dock.add(NIGHT);
            prefs().edit().putBoolean("night_added", true).apply();
            saveDock();
        }
    }

    private void saveDock() {
        prefs().edit().putString(KEY_DOCK, TextUtils.join(",", dock)).apply();
    }

    private void launch(String pkg, View from) {
        if (NIGHT.equals(pkg)) {
            bounce(from);
            handler.postDelayed(() -> startActivity(new Intent(this, NightActivity.class)), 250);
            return;
        }
        PackageManager pm = getPackageManager();
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = pm.getLaunchIntentForPackage(pkg);
        if (i == null) {
            Toast.makeText(this, "Не удалось открыть", Toast.LENGTH_SHORT).show();
            return;
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        final Intent fi = i;
        boolean fromDock = from != null && from.getParent() == dockRow;
        if (fromDock) bounce(from);
        handler.postDelayed(() -> {
            try {
                startActivity(fi);
            } catch (Exception e) {
                Toast.makeText(this, "Не удалось открыть", Toast.LENGTH_SHORT).show();
            }
        }, fromDock ? 260 : 0);
    }

    private void openSettings() {
        Intent[] tries = {
                new Intent("com.xiaomi.mitv.settings.SETTINGS"),
                new Intent(Intent.ACTION_MAIN).setComponent(
                        new ComponentName("com.xiaomi.mitv.settings", "com.xiaomi.mitv.settings.entry.MainActivity")),
                new Intent(Settings.ACTION_SETTINGS),
        };
        for (Intent i : tries) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(i);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
            }
        }
        Toast.makeText(this, "Настройки недоступны", Toast.LENGTH_SHORT).show();
    }

    // ================================================================ clock & weather

    private void tickClock() {
        String d = new SimpleDateFormat("EE d MMM  HH:mm", RU).format(new Date()).replace(".", "");
        clock.setText(d.substring(0, 1).toUpperCase(RU) + d.substring(1));
        if (pictureMode) updatePictureClock();
        long delay = 60_000 - (System.currentTimeMillis() % 60_000) + 50;
        handler.postDelayed(this::tickClock, delay);
    }

    private final Random drift = new Random();

    private void updatePictureClock() {
        Date now = new Date();
        String day = new SimpleDateFormat("EEEE, d MMMM", RU).format(now);
        CharSequence w = weatherLine.getText();
        String extra = day.substring(0, 1).toUpperCase(RU) + day.substring(1)
                + (w != null && w.length() > 0 ? "\n" + w : "");
        android.text.SpannableString s = new android.text.SpannableString(
                new SimpleDateFormat("HH:mm", RU).format(now) + "\n" + extra);
        int cut = s.toString().indexOf('\n');
        s.setSpan(new android.text.style.RelativeSizeSpan(0.3f), cut, s.length(), 0);
        pictureClock.setText(s);
        pictureClock.setTranslationX(drift.nextInt(dp(40)));
        pictureClock.setTranslationY(-drift.nextInt(dp(30)));
    }

    private void loadWeather() {
        new Thread(() -> {
            try {
                String u = "https://api.open-meteo.com/v1/forecast?latitude=" + LAT + "&longitude=" + LON
                        + "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m,is_day"
                        + "&wind_speed_unit=ms&timezone=Europe%2FMoscow&forecast_days=1";
                HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
                c.setConnectTimeout(6000);
                c.setReadTimeout(6000);
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line);
                }
                JSONObject cur = new JSONObject(sb.toString()).getJSONObject("current");
                int t = (int) Math.round(cur.getDouble("temperature_2m"));
                int feels = (int) Math.round(cur.getDouble("apparent_temperature"));
                double wind = cur.getDouble("wind_speed_10m");
                String[] w = describe(cur.getInt("weather_code"), cur.optInt("is_day", 1) == 1);
                handler.post(() -> {
                    weatherLine.setText(w[1] + " " + deg(t) + "  " + CITY + "  ·  " + w[0]
                            + String.format(RU, "  ·  ощущ. %s  ·  %.0f м/с", deg(feels), wind));
                    weatherLoadedAt = System.currentTimeMillis();
                });
            } catch (Exception e) {
                handler.post(() -> {
                    if (weatherLoadedAt == 0) weatherLine.setText(CITY);
                });
            }
        }).start();
    }

    private static String deg(int v) {
        return (v < 0 ? "−" + (-v) : String.valueOf(v)) + "°";
    }

    private static String[] describe(int code, boolean day) {
        switch (code) {
            case 0: return new String[]{"Ясно", day ? "☀️" : "🌙"};
            case 1: return new String[]{"Малооблачно", day ? "🌤️" : "🌙"};
            case 2: return new String[]{"Облачно", "⛅"};
            case 3: return new String[]{"Пасмурно", "☁️"};
            case 45: case 48: return new String[]{"Туман", "🌫️"};
            case 51: case 53: case 55: return new String[]{"Морось", "🌦️"};
            case 56: case 57: case 66: case 67: return new String[]{"Ледяной дождь", "🌧️"};
            case 61: case 63: case 65: return new String[]{"Дождь", "🌧️"};
            case 71: case 73: case 75: case 77: return new String[]{"Снег", "🌨️"};
            case 80: case 81: case 82: return new String[]{"Ливень", "🌧️"};
            case 85: case 86: return new String[]{"Снегопад", "❄️"};
            case 95: case 96: case 99: return new String[]{"Гроза", "⛈️"};
            default: return new String[]{"", "☁️"};
        }
    }

    // ================================================================ animated wallpaper

    /**
     * Misty mountains that breathe: each ridge drifts sideways at its own speed (parallax),
     * fog bands float and the low sun glow slowly pulses.
     * Layers are rendered once at half resolution and moved on the GPU.
     */
    static class MountainView extends View {
        private static final int LAYERS = 7;
        private Bitmap sky;
        private final Bitmap[] ridge = new Bitmap[LAYERS];
        private final float[] speed = new float[LAYERS];
        private final float[] phase = new float[LAYERS];
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint fog = new Paint();
        private final Paint glow = new Paint();
        private final Matrix m = new Matrix();
        private boolean running = false;
        private final long t0 = SystemClock.uptimeMillis();

        MountainView(Context c) {
            super(c);
        }

        void setRunning(boolean r) {
            running = r;
            if (r) postInvalidateOnAnimation();
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            if (w <= 0 || h <= 0) return;
            int bw = (int) (w * 0.56f), bh = (int) (h * 0.5f);
            sky = Bitmap.createBitmap(Math.max(1, w / 4), Math.max(1, h / 4), Bitmap.Config.ARGB_8888);
            Canvas sc = new Canvas(sky);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(new LinearGradient(0, 0, 0, sky.getHeight() * 0.62f,
                    new int[]{0xFF7DB8AC, 0xFFC6D8B3, 0xFFEDE4B4}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            sc.drawRect(0, 0, sky.getWidth(), sky.getHeight(), p);

            Random rnd = new Random(11);
            int far = 0xFF93C6BB, near = 0xFF06304A;
            for (int L = 0; L < LAYERS; L++) {
                float t = L / (float) (LAYERS - 1);
                Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(b);
                float base = bh * (0.47f + 0.07f * L);
                float amp = bh * (0.025f + 0.032f * t);
                double f1 = 1.4 + rnd.nextDouble() * 2, f2 = 4 + rnd.nextDouble() * 4, f3 = 12 + rnd.nextDouble() * 9;
                double p1 = rnd.nextDouble() * 6.28, p2 = rnd.nextDouble() * 6.28, p3 = rnd.nextDouble() * 6.28;
                Path path = new Path();
                path.moveTo(0, bh);
                for (int x = 0; x <= bw; x += 2) {
                    double u = x / (double) bw;
                    double y = base - amp * (Math.sin(u * f1 * 6.28 + p1) * 0.9
                            + Math.sin(u * f2 * 6.28 + p2) * 0.35 + Math.sin(u * f3 * 6.28 + p3) * 0.12);
                    path.lineTo(x, (float) y);
                }
                path.lineTo(bw, bh);
                path.close();
                int col = blend(far, near, (float) Math.pow(t, 0.8));
                Paint rp = new Paint(Paint.ANTI_ALIAS_FLAG);
                rp.setShader(new LinearGradient(0, base - amp, 0, base + bh * 0.3f,
                        col, blend(col, 0xFF031B28, 0.4f), Shader.TileMode.CLAMP));
                c.drawPath(path, rp);
                Paint hz = new Paint();
                hz.setShader(new LinearGradient(0, base - amp * 1.2f, 0, base + amp * 1.6f,
                        0x40EDE4B4, 0x00EDE4B4, Shader.TileMode.CLAMP));
                c.drawRect(0, base - amp * 2, bw, base + amp * 2, hz);
                ridge[L] = b;
                speed[L] = 0.00004f + 0.00009f * t;
                phase[L] = rnd.nextFloat() * 6.28f;
            }
        }

        private static int blend(int a, int b, float t) {
            int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
            int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
            return 0xFF000000 | ((int) (ar + (br - ar) * t) << 16) | ((int) (ag + (bg - ag) * t) << 8)
                    | (int) (ab + (bb - ab) * t);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (sky == null) return;
            int w = getWidth(), h = getHeight();
            long now = SystemClock.uptimeMillis() - t0;

            m.reset();
            m.setScale(w / (float) sky.getWidth(), h / (float) sky.getHeight());
            canvas.drawBitmap(sky, m, paint);

            float pulse = 0.85f + 0.15f * (float) Math.sin(now * 0.0004);
            glow.setShader(new RadialGradient(w * 0.62f, h * 0.45f, h * 0.55f * pulse,
                    0x66FFF6D0, 0x00FFF6D0, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, glow);

            for (int L = 0; L < LAYERS; L++) {
                Bitmap b = ridge[L];
                if (b == null) continue;
                float scale = h / (float) b.getHeight();
                float extra = b.getWidth() * scale - w;
                float x = -extra / 2f + (float) Math.sin(now * speed[L] + phase[L]) * extra / 2f;
                float y = (float) Math.sin(now * speed[L] * 0.7 + phase[L]) * h * 0.004f * (L + 1);
                m.reset();
                m.setScale(scale, scale);
                m.postTranslate(x, y);
                canvas.drawBitmap(b, m, paint);

                // fog band between ridges: slowly rises, falls and breathes
                if (L == 2 || L == 4) {
                    float fy = h * (0.56f + 0.04f * L) + (float) Math.sin(now * 0.00025 + L) * h * 0.015f;
                    int a = (int) (40 + 24 * Math.sin(now * 0.0003 + L * 1.7));
                    int c0 = a << 24 | 0xFFFFFF;
                    fog.setShader(new LinearGradient(0, fy - h * 0.06f, 0, fy + h * 0.06f,
                            new int[]{0x00FFFFFF, c0, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
                    canvas.drawRect(0, fy - h * 0.06f, w, fy + h * 0.06f, fog);
                }
            }
            if (running) postInvalidateOnAnimation();
        }
    }
}
