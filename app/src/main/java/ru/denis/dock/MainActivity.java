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

    private TextView clock, date, weatherTemp, weatherLine, weatherExtra;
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

        // Clock, top left
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        clock = text(110, Color.WHITE, "sans-serif-thin");
        date = text(26, 0xE6FFFFFF, "sans-serif-light");
        date.setPadding(dp(6), dp(8), 0, 0);
        left.addView(clock);
        left.addView(date);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        lp.setMargins(dp(56), dp(40), 0, 0);
        root.addView(left, lp);

        // Weather, top right
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.END);
        weatherTemp = text(84, Color.WHITE, "sans-serif-thin");
        weatherLine = text(22, 0xE6FFFFFF, "sans-serif-light");
        weatherExtra = text(18, 0xB3FFFFFF, "sans-serif-light");
        weatherLine.setPadding(0, dp(8), 0, 0);
        weatherExtra.setPadding(0, dp(6), 0, 0);
        weatherTemp.setGravity(Gravity.END);
        weatherLine.setGravity(Gravity.END);
        weatherExtra.setGravity(Gravity.END);
        right.addView(weatherTemp);
        right.addView(weatherLine);
        right.addView(weatherExtra);
        FrameLayout.LayoutParams rp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        rp.setMargins(0, dp(52), dp(56), 0);
        root.addView(right, rp);

        // Dock, bottom centre
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        scroll.setFillViewport(false);
        scroll.setPadding(dp(40), dp(70), dp(40), dp(16));

        dockRow = new LinearLayout(this);
        dockRow.setOrientation(LinearLayout.HORIZONTAL);
        dockRow.setGravity(Gravity.BOTTOM);
        dockRow.setClipChildren(false);
        dockRow.setClipToPadding(false);
        dockRow.setPadding(dp(18), dp(12), dp(18), dp(12));
        GradientDrawable glass = new GradientDrawable();
        glass.setColor(0x38FFFFFF);
        glass.setCornerRadius(dp(30));
        glass.setStroke(dp(1), 0x55FFFFFF);
        dockRow.setBackground(glass);
        scroll.addView(dockRow, new FrameLayout.LayoutParams(-2, -2));

        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        bp.setMargins(0, 0, 0, dp(28));
        root.addView(scroll, bp);

        // All apps layer
        allAppsLayer = new FrameLayout(this);
        allAppsLayer.setBackgroundColor(0xE6101018);
        allAppsLayer.setVisibility(View.GONE);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(34, Color.WHITE, "sans-serif-light");
        title.setText("Приложения");
        title.setPadding(dp(64), dp(40), 0, dp(20));
        col.addView(title);
        grid = new GridView(this);
        grid.setNumColumns(6);
        grid.setVerticalSpacing(dp(18));
        grid.setHorizontalSpacing(dp(18));
        grid.setPadding(dp(56), dp(10), dp(56), dp(40));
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

    private GradientDrawable tileBg(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(24));
        return g;
    }

    /** One dock icon: a name label above a rounded tile. */
    private View dockItem(String label, Drawable icon, String glyph, int tileColor) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        item.setClipChildren(false);
        item.setFocusable(true);
        item.setFocusableInTouchMode(true);

        TextView name = text(16, Color.WHITE, "sans-serif-medium");
        name.setText(label);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setMaxWidth(dp(220));
        name.setPadding(dp(12), dp(4), dp(12), dp(4));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(0x99000000);
        pill.setCornerRadius(dp(14));
        name.setBackground(pill);
        name.setAlpha(0f);
        name.setTag("label");
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-2, -2);
        nlp.bottomMargin = dp(14);
        item.addView(name, nlp);

        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(tileBg(tileColor));
        tile.setElevation(dp(6));
        if (icon != null) {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(icon);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            tile.addView(iv, new FrameLayout.LayoutParams(dp(70), dp(70), Gravity.CENTER));
        } else {
            TextView g = text(44, Color.WHITE, "sans-serif-light");
            g.setText(glyph);
            g.setGravity(Gravity.CENTER);
            tile.addView(g, new FrameLayout.LayoutParams(-1, -1));
        }
        item.addView(tile, new LinearLayout.LayoutParams(dp(96), dp(96)));

        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-2, -2);
        ilp.setMargins(dp(10), 0, dp(10), 0);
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
            float s = d == 0 ? 1.38f : d == 1 ? 1.14f : 1f;
            float ty = d == 0 ? -dp(18) : d == 1 ? -dp(5) : 0;
            c.setPivotX(c.getWidth() / 2f);
            c.setPivotY(c.getHeight());
            c.animate().scaleX(s).scaleY(s).translationY(ty).setDuration(160)
                    .setInterpolator(new DecelerateInterpolator()).start();
            View label = c.findViewWithTag("label");
            if (label != null) label.animate().alpha(d == 0 ? 1f : 0f).setDuration(140).start();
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

        for (String pkg : dock) {
            App a = apps.get(pkg);
            if (a == null) continue;
            View item = dockItem(a.label, a.icon, null, 0x26FFFFFF);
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
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(2), dp(80));
        sp.setMargins(dp(10), 0, dp(10), dp(8));
        sep.setLayoutParams(sp);
        sep.setFocusable(false);
        dockRow.addView(sep);

        View all = dockItem("Все приложения", null, "▦", 0xCC3A7BFF);
        all.setOnClickListener(v -> openAllApps());
        all.setOnKeyListener(this::dockKey);
        dockRow.addView(all);

        View settings = dockItem("Настройки", null, "⚙", 0xCC6B6B78);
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
                FrameLayout tile = new FrameLayout(MainActivity.this);
                tile.setBackground(tileBg(0x26FFFFFF));
                ImageView iv = new ImageView(MainActivity.this);
                iv.setImageDrawable(a.icon);
                tile.addView(iv, new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER));
                cell.addView(tile, new LinearLayout.LayoutParams(dp(92), dp(92)));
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
        clock.setText(new SimpleDateFormat("HH:mm", RU).format(now));
        String d = new SimpleDateFormat("EEEE, d MMMM", RU).format(now);
        date.setText(d.substring(0, 1).toUpperCase(RU) + d.substring(1));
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
                    weatherTemp.setText(w[1] + " " + deg(t));
                    weatherLine.setText(CITY + "  ·  " + w[0] + "  ·  ↑" + deg(hi) + "  ↓" + deg(lo));
                    weatherExtra.setText(String.format(RU, "Ощущается %s  ·  Ветер %.0f м/с  ·  Влажность %d%%",
                            deg(feels), wind, hum));
                    weatherLoadedAt = System.currentTimeMillis();
                });
            } catch (Exception e) {
                handler.post(() -> {
                    if (weatherLoadedAt == 0) {
                        weatherTemp.setText("");
                        weatherLine.setText(CITY);
                        weatherExtra.setText("Погода временно недоступна");
                    }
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
}
