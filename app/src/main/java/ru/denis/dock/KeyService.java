package ru.denis.dock;

import android.accessibilityservice.AccessibilityService;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.OvershootInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Screen presets on the remote's right-hand button (the menu key), with an iOS-style card.
 * Each short press moves to the next preset. A full-screen colour filter dims and warms
 * the picture over every app and video; brightness is also set when the TV allows it.
 */
public class KeyService extends AccessibilityService {

    static final String[] NAME = {"Обычный", "Яркий день", "Кино", "Тёплый вечер", "Ночь", "Сон"};
    static final String[] EMOJI = {"☀️", "🌞", "🎬", "🕯️", "🌙", "😴"};
    static final String[] HINT = {
            "Как задумано производителем",
            "Максимальная яркость",
            "Чуть темнее, глубже чёрный",
            "Тёплый свет, мягче для глаз",
            "Очень тускло и тепло, не слепит",
            "Почти тёмный экран, только звук",
    };
    /** Filter colour laid over the whole screen. */
    static final int[] FILTER = {0x00000000, 0x00000000, 0x38000000, 0x2EFF8C1A, 0xB0120A00, 0xE0000000};
    /** Backlight 0..255, -1 = leave as it was. */
    static final int[] BRIGHT = {-1, 255, 180, 150, 15, 0};

    private static final String TAG = "DockKey";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private View filter;
    private LinearLayout hud;
    private TextView[] rows;
    private int current;
    private int filterColor = 0;
    private boolean hudShown = false;
    private long lastPress = 0;

    private final Runnable hideHud = this::removeHud;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        current = prefs().getInt("preset", 0);
        addFilter();
        apply(current, false);
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("screen", MODE_PRIVATE);
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        Log.d(TAG, "key code=" + e.getKeyCode() + " action=" + e.getAction() + " repeat=" + e.getRepeatCount());
        if (e.getKeyCode() != KeyEvent.KEYCODE_MENU) return false;
        if (e.getAction() == KeyEvent.ACTION_UP) {
            long now = SystemClock.uptimeMillis();
            // first press only shows the card; further presses within it move to the next preset
            if (hudShown && now - lastPress < 3000) current = (current + 1) % NAME.length;
            lastPress = now;
            apply(current, true);
            showHud();
        }
        return true;
    }

    private void addFilter() {
        filter = new View(this);
        filter.setBackgroundColor(0);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        try {
            wm.addView(filter, lp);
        } catch (Exception ex) {
            Log.w(TAG, "filter", ex);
        }
    }

    private void apply(int p, boolean animate) {
        prefs().edit().putInt("preset", p).apply();
        int to = FILTER[p];
        if (animate) {
            ValueAnimator a = ValueAnimator.ofObject(new ArgbEvaluator(), filterColor, to);
            a.setDuration(600);
            a.addUpdateListener(an -> filter.setBackgroundColor((Integer) an.getAnimatedValue()));
            a.start();
        } else {
            filter.setBackgroundColor(to);
        }
        filterColor = to;
        setBrightness(BRIGHT[p]);
    }

    private void setBrightness(int value) {
        try {
            if (!Settings.System.canWrite(this)) return;
            SharedPreferences sp = prefs();
            if (!sp.contains("orig_brightness")) {
                sp.edit().putInt("orig_brightness",
                        Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 200)).apply();
            }
            int v = value < 0 ? sp.getInt("orig_brightness", 200) : value;
            Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, v);
        } catch (Exception ex) {
            Log.w(TAG, "brightness", ex);
        }
    }

    // ------------------------------------------------------------- iOS-style card

    private void showHud() {
        if (hud == null) buildHud();
        for (int i = 0; i < rows.length; i++) styleRow(i, i == current);
        if (!hudShown) {
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.CENTER_VERTICAL | Gravity.END;
            lp.x = dp(48);
            try {
                wm.addView(hud, lp);
                hudShown = true;
                hud.setAlpha(0f);
                hud.setScaleX(0.85f);
                hud.setScaleY(0.85f);
                hud.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(260)
                        .setInterpolator(new OvershootInterpolator(1.3f)).start();
            } catch (Exception ex) {
                Log.w(TAG, "hud", ex);
            }
        }
        handler.removeCallbacks(hideHud);
        handler.postDelayed(hideHud, 3000);
    }

    private void removeHud() {
        if (!hudShown) return;
        hud.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).setDuration(220).withEndAction(() -> {
            try {
                wm.removeView(hud);
            } catch (Exception ignored) {
            }
            hudShown = false;
        }).start();
    }

    private void buildHud() {
        hud = new LinearLayout(this);
        hud.setOrientation(LinearLayout.VERTICAL);
        hud.setPadding(dp(14), dp(16), dp(14), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF01C1C1E);
        bg.setCornerRadius(dp(26));
        bg.setStroke(dp(1), 0x33FFFFFF);
        hud.setBackground(bg);
        hud.setElevation(dp(12));

        TextView title = new TextView(this);
        title.setText("Режим экрана");
        title.setTextColor(0x99FFFFFF);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setPadding(dp(12), 0, 0, dp(10));
        hud.addView(title);

        rows = new TextView[NAME.length];
        for (int i = 0; i < NAME.length; i++) {
            TextView r = new TextView(this);
            r.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            r.setTextColor(Color.WHITE);
            r.setPadding(dp(14), dp(10), dp(18), dp(10));
            r.setMinWidth(dp(320));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(3);
            hud.addView(r, lp);
            rows[i] = r;
        }
        TextView foot = new TextView(this);
        foot.setText("Нажмите ещё раз, чтобы переключить");
        foot.setTextColor(0x66FFFFFF);
        foot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        foot.setPadding(dp(12), dp(10), 0, 0);
        hud.addView(foot);
    }

    private void styleRow(int i, boolean on) {
        TextView r = rows[i];
        r.setText(EMOJI[i] + "   " + NAME[i] + (on ? "   ✓" : "") + (on ? "\n        " + HINT[i] : ""));
        r.setTypeface(Typeface.create(on ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        if (on) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(0xFF0A84FF);
            g.setCornerRadius(dp(14));
            r.setBackground(g);
        } else {
            r.setBackground(null);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        try {
            if (filter != null) wm.removeView(filter);
        } catch (Exception ignored) {
        }
        super.onDestroy();
    }
}
