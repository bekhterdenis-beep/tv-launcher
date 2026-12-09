package ru.denis.dock;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Random;

/** Night mode: pure black screen, backlight at minimum, a tiny dim clock in the corner. Any button exits. */
public class NightActivity extends Activity {

    static volatile boolean active = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random rnd = new Random();
    private TextView clock;
    private int savedBrightness = -1, savedMode = -1;
    private final SimpleDateFormat fmt = new SimpleDateFormat("HH:mm", new Locale("ru"));

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            clock.setText(fmt.format(new Date()));
            handler.postDelayed(this, 15000);
        }
    };

    private final Runnable drift = new Runnable() {
        @Override
        public void run() {
            clock.animate().translationX(rnd.nextInt(dp(60)) - dp(30)).translationY(rnd.nextInt(dp(40)) - dp(20))
                    .setDuration(4000).start();
            handler.postDelayed(this, 10 * 60 * 1000L);
        }
    };

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        w.getDecorView().setBackgroundColor(Color.BLACK);
        WindowManager.LayoutParams lp = w.getAttributes();
        lp.screenBrightness = 0f;
        w.setAttributes(lp);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        clock = new TextView(this);
        clock.setTextColor(0xFF606060);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_PX, getResources().getDisplayMetrics().heightPixels * 0.42f);
        clock.setLetterSpacing(0.02f);
        clock.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
        clock.setIncludeFontPadding(false);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        root.addView(clock, cp);
        setContentView(root);
        hideBars();
    }

    private void hideBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override
    protected void onResume() {
        super.onResume();
        active = true;
        hideBars();
        dimSystem();
        handler.post(tick);
        handler.postDelayed(drift, 10 * 60 * 1000L);
    }

    @Override
    protected void onPause() {
        active = false;
        handler.removeCallbacks(tick);
        handler.removeCallbacks(drift);
        restoreSystem();
        super.onPause();
    }

    private void dimSystem() {
        try {
            if (!Settings.System.canWrite(this)) return;
            savedMode = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, -1);
            savedBrightness = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, -1);
            Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 0);
        } catch (Exception ignored) {
        }
    }

    private void restoreSystem() {
        try {
            if (!Settings.System.canWrite(this)) return;
            if (savedBrightness >= 0)
                Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, savedBrightness);
            if (savedMode >= 0)
                Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, savedMode);
        } catch (Exception ignored) {
        }
        savedBrightness = -1;
        savedMode = -1;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
                || keyCode == KeyEvent.KEYCODE_VOLUME_MUTE) {
            return super.onKeyDown(keyCode, event);
        }
        finish();
        return true;
    }
}
