package ru.denis.dock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A minimal macOS-style home screen for Android TV: clock and weather on top,
 * one glass dock row at the bottom. Down from the dock opens all apps.
 * Hold OK on any app to add, move or remove it from the dock.
 */
public class MainActivity extends Activity {

    // Weather location: Vidnoye (Leninsky district, Moscow Oblast).
    private static final double LAT = 55.552;
    private static final double LON = 37.709;
    private static final String CITY = "Видное";

    private static final String PREFS = "dock";
    private static final String KEY_DOCK = "apps";
    private static final String[] DEFAULT_DOCK = {
            "com.google.android.youtube.tv",
            "ru.kinopoisk.tv",
            "ru.ivi.client",
            "ru.rutube.app",
            "com.vk.tv",
            "ru.mts.mtstv",
            "ru.rt.atv.ultimate",
            "com.falcofemoralis.hdrezkaapp",
            "mobi.zona",
            "org.videolan.vlc",
            "org.mozilla.tv.firefox",
    };
    private static final String[] HIDDEN = {
            "com.cybercat.acbridge",
            "org.liskovsoft.leankeykeyboard.pro",
            "com.spocky.projengmenu",
            "dev.vardxn.puretv",
    };

    private static final Locale RU = new Locale("ru");

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, App> apps = new LinkedHashMap<>();
    private final List<String> dock = new ArrayList<>();

    private TextView clock, weatherLine;
    private LinearLayout dockRow;
    private FrameLayout allAppsLayer;
    private GridView grid;
    private long weatherLoadedAt = 0;

    static class App {
        String pkg;
        String label;
        Drawable icon;
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        loadApps();
        loadDock();
        renderDock();
        tickClock();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadApps();
        pruneDock();
        renderDock();
        if (System.currentTimeMillis() - weatherLoadedAt > 20 * 60 * 1000L) loadWeather();
        if (allAppsLayer.getVisibility() != View.VISIBLE) focusDock();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Home pressed while already home: close the app grid and return to the dock.
        closeAllApps();
    }

    @Override
    public void onBackPressed() {
        if (allAppsLayer.getVisibility() == View.VISIBLE) closeAllApps();
        // Otherwise stay: a home screen never closes.
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---------------------------------------------------------------- UI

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

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setClipChildren(false);

        // Wallpaper: layered misty mountains, drawn in code.
        root.addView(new MountainView(this), new FrameLayout.LayoutParams(-1, -1));

        // macOS-style menu bar on top
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(22), 0, dp(22), 0);
        bar.setBackgroundColor(0xD9F4F4F4);
        TextView brand = barText(true);
        brand.setText("Mi TV");
        bar.addView(brand);
        for (String m : new String[]{"Спальня", "Приложения", "Настройки"}) {
            TextView t = barText(false);
            t.setText(m);
            t.setPadding(dp(22), 0, 0, 0);
            bar.addView(t);
        }
        View spacer = new View(this);
        bar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        weatherLine = barText(false);
        bar.addView(weatherLine);
        clock = barText(false);
        clock.setPadding(dp(24), 0, 0, 0);
        bar.addView(clock);
        root.addView(bar, new FrameLayout.LayoutParams(-1, dp(34), Gravity.TOP));

        // Dock, flush with the bottom edge
        dockRow = new LinearLayout(this);
        dockRow.setOrientation(LinearLayout.HORIZONTAL);
        dockRow.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        dockRow.setClipChildren(false);
        dockRow.setClipToPadding(false);
        dockRow.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable glass = new GradientDrawable();
        glass.setColor(0x8C0E3A57);
        glass.setCornerRadii(new float[]{dp(12), dp(12), dp(12), dp(12), 0, 0, 0, 0});
        glass.setStroke(dp(1), 0x40FFFFFF);
        dockRow.setBackground(glass);
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        root.addView(dockRow, bp);

        // Launchpad-style all apps layer
        allAppsLayer = new FrameLayout(this);
        allAppsLayer.setBackgroundColor(0xD9082233);
        allAppsLayer.setVisibility(View.GONE);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(30, Color.WHITE, "sans-serif-light");
        title.setText("Все приложения");
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        title.setPadding(0, dp(40), 0, dp(24));
        col.addView(title, new LinearLayout.LayoutParams(-1, -2));
        grid = new GridView(this);
        grid.setNumColumns(7);
        grid.setVerticalSpacing(dp(22));
        grid.setHorizontalSpacing(dp(10));
        grid.setPadding(dp(80), dp(10), dp(80), dp(40));
        grid.setClipToPadding(false);
        grid.setSelector(new GradientDrawable());
        grid.setDrawSelectorOnTop(false);
        grid.setOnItemClickListener((p, v, pos, id) -> {
            App a = (App) p.getItemAtPosition(pos);
            launch(a.pkg);
        });
        grid.setOnItemLongClickListener((p, v, pos, id) -> {
            App a = (App) p.getItemAtPosition(pos);
            showGridMenu(a);
            return true;
        });
        grid.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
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
        col.addView(grid, new LinearLayout.LayoutParams(-1, -1));
        allAppsLayer.addView(col, new FrameLayout.LayoutParams(-1, -1));
        root.addView(allAppsLayer, new FrameLayout.LayoutParams(-1, -1));

        return root;
    }

    private TextView barText(boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setTextColor(0xFF1C1C1E);
        t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        t.setSingleLine(true);
        return t;
    }

    /** Icon size so the whole dock fits on one screen row, like macOS. */
    private int iconSize() {
        int n = dock.size() + 2;
        int screen = getResources().getDisplayMetrics().widthPixels;
        int avail = screen - dp(160) - dp(40);
        int per = avail / Math.max(n, 1) - dp(12);
        return Math.max(dp(40), Math.min(dp(64), per));
    }

    private GradientDrawable tileBg(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(24));
        return g;
    }

    private void roundClip(View v, final float radius) {
        v.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        v.setClipToOutline(true);
    }

    /** One dock icon: a name tooltip above the icon itself (the icon is the tile). */
    private View dockItem(String label, Drawable icon, String glyph, int tileColor, int size) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        item.setClipChildren(false);
        item.setClipToPadding(false);
        item.setFocusable(true);
        item.setFocusableInTouchMode(true);

        TextView name = new TextView(this);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        name.setTextColor(0xFF1C1C1E);
        name.setText(label);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setMaxWidth(dp(200));
        name.setPadding(dp(10), dp(3), dp(10), dp(3));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(0xE6F2F2F2);
        pill.setCornerRadius(dp(6));
        name.setBackground(pill);
        name.setAlpha(0f);
        name.setTag("label");
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-2, -2);
        nlp.bottomMargin = dp(10);
        item.addView(name, nlp);

        View tileView;
        if (icon != null) {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(icon);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            tileView = iv;
        } else {
            TextView g = new TextView(this);
            g.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * 0.55f);
            g.setTextColor(Color.WHITE);
            g.setGravity(Gravity.CENTER);
            g.setIncludeFontPadding(false);
            g.setText(glyph);
            g.setBackground(tileBg(tileColor));
            tileView = g;
        }
        roundClip(tileView, size * 0.22f);
        item.addView(tileView, new LinearLayout.LayoutParams(size, size));

        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-2, -2);
        ilp.setMargins(dp(6), 0, dp(6), 0);
        item.setLayoutParams(ilp);

        item.setOnFocusChangeListener((v, has) -> magnify());
        return item;
    }

    /** macOS-style magnification: focused icon grows and lifts, neighbours grow a little. */
    private void magnify() {
        int focused = -1;
        for (int i = 0; i < dockRow.getChildCount(); i++) {
            if (dockRow.getChildAt(i).hasFocus() || dockRow.getChildAt(i).isFocused()) focused = i;
        }
        for (int i = 0; i < dockRow.getChildCount(); i++) {
            View c = dockRow.getChildAt(i);
            if (!c.isFocusable()) continue;
            int d = focused < 0 ? 99 : Math.abs(i - focused);
            float s = d == 0 ? 1.5f : d == 1 ? 1.2f : 1f;
            float ty = d == 0 ? -dp(10) : d == 1 ? -dp(3) : 0;
            c.setPivotX(c.getWidth() / 2f);
            c.setPivotY(c.getHeight());
            c.animate().scaleX(s).scaleY(s).translationY(ty).setDuration(150)
                    .setInterpolator(new DecelerateInterpolator()).start();
            View label = c.findViewWithTag("label");
            if (label != null) label.animate().alpha(d == 0 ? 1f : 0f).setDuration(120).start();
        }
    }

    private void animateTile(View v, boolean on) {
        float s = on ? 1.12f : 1f;
        v.animate().scaleX(s).scaleY(s).setDuration(140).start();
        v.setAlpha(on ? 1f : 0.85f);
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
            item.setOnClickListener(v -> launch(pkg));
            item.setOnLongClickListener(v -> {
                showDockMenu(pkg);
                return true;
            });
            item.setOnKeyListener(this::dockKey);
            dockRow.addView(item);
        }

        // Separator, as in the macOS dock
        View sep = new View(this);
        sep.setBackgroundColor(0x66FFFFFF);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(1), size);
        sp.setMargins(dp(10), 0, dp(10), 0);
        sep.setLayoutParams(sp);
        sep.setFocusable(false);
        dockRow.addView(sep);

        View all = dockItem("Все приложения", null, "▦", 0xFF3A7BFF, size);
        all.setOnClickListener(v -> openAllApps());
        all.setOnKeyListener(this::dockKey);
        dockRow.addView(all);

        View settings = dockItem("Настройки", null, "⚙", 0xFF8E8E93, size);
        settings.setOnClickListener(v -> openSettings());
        settings.setOnKeyListener(this::dockKey);
        dockRow.addView(settings);

        if (focusedIndex >= 0) {
            int i = Math.min(focusedIndex, dockRow.getChildCount() - 1);
            View c = dockRow.getChildAt(i);
            if (!c.isFocusable() && i > 0) c = dockRow.getChildAt(i - 1);
            c.requestFocus();
        }
        dockRow.post(this::magnify);
    }

    private boolean dockKey(View v, int keyCode, KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            openAllApps();
            return true;
        }
        if (e.getAction() == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            return true; // nothing above the dock to move to
        }
        return false;
    }

    private void focusDock() {
        dockRow.post(() -> {
            if (dockRow.getFocusedChild() == null && dockRow.getChildCount() > 0) {
                dockRow.getChildAt(0).requestFocus();
            }
            magnify();
        });
    }

    // ---------------------------------------------------------------- all apps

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
                cell.setAlpha(0.85f);
                ImageView iv = new ImageView(MainActivity.this);
                iv.setImageDrawable(a.icon);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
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
        allAppsLayer.setVisibility(View.VISIBLE);
        allAppsLayer.setAlpha(0f);
        allAppsLayer.animate().alpha(1f).setDuration(180).start();
        grid.requestFocus();
        grid.setSelection(0);
    }

    private void closeAllApps() {
        if (allAppsLayer.getVisibility() != View.VISIBLE) return;
        allAppsLayer.setVisibility(View.GONE);
        focusDock();
    }

    // ---------------------------------------------------------------- menus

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
                        View c = dockRow.getChildAt(Math.min(ni, dockRow.getChildCount() - 1));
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
                        launch(a.pkg);
                    }
                })
                .show();
    }

    // ---------------------------------------------------------------- apps

    private void loadApps() {
        PackageManager pm = getPackageManager();
        Map<String, App> found = new HashMap<>();
        for (String cat : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory(cat);
            List<ResolveInfo> list = pm.queryIntentActivities(q, 0);
            for (ResolveInfo ri : list) {
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(getPackageName()) || found.containsKey(pkg)) continue;
                boolean hidden = false;
                for (String h : HIDDEN) if (h.equals(pkg)) hidden = true;
                if (hidden) continue;
                App a = new App();
                a.pkg = pkg;
                a.label = String.valueOf(ri.loadLabel(pm));
                try {
                    a.icon = pm.getApplicationIcon(pkg);
                } catch (PackageManager.NameNotFoundException e) {
                    a.icon = ri.loadIcon(pm);
                }
                found.put(pkg, a);
            }
        }
        List<App> sorted = new ArrayList<>(found.values());
        Collections.sort(sorted, (x, y) -> x.label.compareToIgnoreCase(y.label));
        apps.clear();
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
    }

    private void pruneDock() {
        // Keep the user's order; just skip apps that are gone (renderDock ignores them).
    }

    private void saveDock() {
        prefs().edit().putString(KEY_DOCK, TextUtils.join(",", dock)).apply();
    }

    private void launch(String pkg) {
        PackageManager pm = getPackageManager();
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = pm.getLaunchIntentForPackage(pkg);
        if (i == null) {
            Toast.makeText(this, "Не удалось открыть", Toast.LENGTH_SHORT).show();
            return;
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "Не удалось открыть", Toast.LENGTH_SHORT).show();
        }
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

    // ---------------------------------------------------------------- clock

    private void tickClock() {
        Date now = new Date();
        String d = new SimpleDateFormat("EE d MMM  HH:mm", RU).format(now).replace(".", "");
        clock.setText(d.substring(0, 1).toUpperCase(RU) + d.substring(1));
        long delay = 60_000 - (System.currentTimeMillis() % 60_000) + 50;
        handler.postDelayed(this::tickClock, delay);
    }

    // ---------------------------------------------------------------- weather

    private void loadWeather() {
        new Thread(() -> {
            try {
                String u = "https://api.open-meteo.com/v1/forecast?latitude=" + LAT + "&longitude=" + LON
                        + "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m,is_day"
                        + "&daily=temperature_2m_max,temperature_2m_min&wind_speed_unit=ms"
                        + "&timezone=Europe%2FMoscow&forecast_days=1";
                HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
                c.setConnectTimeout(6000);
                c.setReadTimeout(6000);
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line);
                }
                JSONObject j = new JSONObject(sb.toString());
                JSONObject cur = j.getJSONObject("current");
                JSONObject daily = j.getJSONObject("daily");
                int t = (int) Math.round(cur.getDouble("temperature_2m"));
                int feels = (int) Math.round(cur.getDouble("apparent_temperature"));
                int hum = cur.getInt("relative_humidity_2m");
                double wind = cur.getDouble("wind_speed_10m");
                int code = cur.getInt("weather_code");
                boolean day = cur.optInt("is_day", 1) == 1;
                int hi = (int) Math.round(daily.getJSONArray("temperature_2m_max").getDouble(0));
                int lo = (int) Math.round(daily.getJSONArray("temperature_2m_min").getDouble(0));
                String[] w = describe(code, day);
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
        handler.postDelayed(() -> {
            if (System.currentTimeMillis() - weatherLoadedAt > 20 * 60 * 1000L) loadWeather();
        }, 21 * 60 * 1000L);
    }

    private static String deg(int v) {
        return (v < 0 ? "−" + (-v) : String.valueOf(v)) + "°";
    }

    /** WMO weather code -> {Russian description, emoji}. */
    private static String[] describe(int code, boolean day) {
        switch (code) {
            case 0: return new String[]{"Ясно", day ? "☀️" : "🌙"};
            case 1: return new String[]{"Преимущественно ясно", day ? "🌤️" : "🌙"};
            case 2: return new String[]{"Переменная облачность", "⛅"};
            case 3: return new String[]{"Пасмурно", "☁️"};
            case 45: case 48: return new String[]{"Туман", "🌫️"};
            case 51: case 53: case 55: return new String[]{"Морось", "🌦️"};
            case 56: case 57: return new String[]{"Ледяная морось", "🌧️"};
            case 61: case 63: case 65: return new String[]{"Дождь", "🌧️"};
            case 66: case 67: return new String[]{"Ледяной дождь", "🌧️"};
            case 71: case 73: case 75: case 77: return new String[]{"Снег", "🌨️"};
            case 80: case 81: case 82: return new String[]{"Ливень", "🌧️"};
            case 85: case 86: return new String[]{"Снегопад", "❄️"};
            case 95: case 96: case 99: return new String[]{"Гроза", "⛈️"};
            default: return new String[]{"", "☁️"};
        }
    }

    /** Layered misty mountains (teal hills fading into a pale sky), rendered once into a bitmap. */
    static class MountainView extends View {
        private android.graphics.Bitmap bmp;

        MountainView(Context c) {
            super(c);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            if (w <= 0 || h <= 0) return;
            bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(bmp);
            android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

            p.setShader(new android.graphics.LinearGradient(0, 0, 0, h * 0.62f,
                    new int[]{0xFF86BFB0, 0xFFC9D9B4, 0xFFE9E2B3},
                    new float[]{0f, 0.55f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);

            int layers = 7;
            int far = 0xFF8FC2B8, near = 0xFF07324A;
            java.util.Random rnd = new java.util.Random(7);
            for (int L = 0; L < layers; L++) {
                float t = L / (float) (layers - 1);
                float base = h * (0.47f + 0.07f * L);
                float amp = h * (0.025f + 0.03f * t);
                double f1 = 1.5 + rnd.nextDouble() * 2, f2 = 4 + rnd.nextDouble() * 4, f3 = 11 + rnd.nextDouble() * 8;
                double p1 = rnd.nextDouble() * 6.28, p2 = rnd.nextDouble() * 6.28, p3 = rnd.nextDouble() * 6.28;
                android.graphics.Path path = new android.graphics.Path();
                path.moveTo(0, h);
                for (int x = 0; x <= w; x += 4) {
                    double u = x / (double) w;
                    double y = base - amp * (Math.sin(u * f1 * 6.28 + p1) * 0.9
                            + Math.sin(u * f2 * 6.28 + p2) * 0.35
                            + Math.sin(u * f3 * 6.28 + p3) * 0.12);
                    path.lineTo(x, (float) y);
                }
                path.lineTo(w, h);
                path.close();
                int col = blend(far, near, (float) Math.pow(t, 0.8));
                p.setShader(new android.graphics.LinearGradient(0, base - amp, 0, base + h * 0.25f,
                        col, blend(col, 0xFF04202F, 0.35f), android.graphics.Shader.TileMode.CLAMP));
                c.drawPath(path, p);
                p.setShader(null);
                p.setShader(new android.graphics.LinearGradient(0, base - amp, 0, base + amp * 1.5f,
                        0x33E9E2B3, 0x00E9E2B3, android.graphics.Shader.TileMode.CLAMP));
                c.drawRect(0, base - amp * 2, w, base + amp * 2, p);
                p.setShader(null);
            }
        }

        private static int blend(int a, int b, float t) {
            int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
            int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
            return 0xFF000000 | ((int) (ar + (br - ar) * t) << 16) | ((int) (ag + (bg - ag) * t) << 8)
                    | (int) (ab + (bb - ab) * t);
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            if (bmp != null) canvas.drawBitmap(bmp, 0, 0, null);
        }
    }
}
