package ru.denis.dock;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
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
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.Random;
import java.util.Scanner;

/**
 * Night mode: pure black screen, backlight at minimum, a big dim clock. Any button exits.
 * With the sunrise alarm set, the screen slowly turns into a dawn during the last 30 minutes,
 * then says good morning with the weather and soft chimes.
 */
public class NightActivity extends Activity {

    static volatile boolean active = false;
    static final String PREFS = "night";
    static final String KEY_SUNRISE = "sunrise"; // minutes after midnight, -1 = off
    private static final int DAWN_MIN = 30;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random rnd = new Random();
    private FrameLayout root;
    private TextView clock, alarmLabel, greeting;
    private int savedBrightness = -1, savedMode = -1;
    private final SimpleDateFormat fmt = new SimpleDateFormat("HH:mm", new Locale("ru"));
    private boolean morningShown = false;
    private volatile boolean chiming = false;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            clock.setText(fmt.format(new Date()));
            sunrise();
            handler.postDelayed(this, 5000);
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
        setWindowBrightness(0f);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);

        greeting = new TextView(this);
        greeting.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        greeting.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        greeting.setGravity(Gravity.CENTER);
        greeting.setVisibility(View.GONE);
        col.addView(greeting, new LinearLayout.LayoutParams(-2, -2));

        clock = new TextView(this);
        clock.setTextColor(0xFF606060);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_PX, getResources().getDisplayMetrics().heightPixels * 0.42f);
        clock.setLetterSpacing(0.02f);
        clock.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
        clock.setIncludeFontPadding(false);
        col.addView(clock, new LinearLayout.LayoutParams(-2, -2));

        alarmLabel = new TextView(this);
        alarmLabel.setTextColor(0xFF3A3A3A);
        alarmLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        alarmLabel.setGravity(Gravity.CENTER);
        col.addView(alarmLabel, new LinearLayout.LayoutParams(-2, -2));

        root.addView(col, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(root);
        hideBars();
    }

    private void setWindowBrightness(float v) {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = v;
        getWindow().setAttributes(lp);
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
        chiming = false;
        handler.removeCallbacks(tick);
        handler.removeCallbacks(drift);
        restoreSystem();
        super.onPause();
    }

    private static int lerp(int a, int b, double t) {
        t = Math.max(0, Math.min(1, t));
        int aa = (a >>> 24), ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int ba = (b >>> 24), br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return ((int) (aa + (ba - aa) * t) << 24) | ((int) (ar + (br - ar) * t) << 16)
                | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
    }

    /** Dawn colours: night, deep red, orange, warm daylight. */
    private static int dawn(double p) {
        int[] stops = {0xFF000000, 0xFF1A0302, 0xFF5C1406, 0xFFB8420E, 0xFFF08A2E, 0xFFFFD39A};
        double x = Math.max(0, Math.min(1, p)) * (stops.length - 1);
        int i = Math.min(stops.length - 2, (int) x);
        return lerp(stops[i], stops[i + 1], x - i);
    }

    private void sunrise() {
        int alarm = getSharedPreferences(PREFS, MODE_PRIVATE).getInt(KEY_SUNRISE, -1);
        if (alarm < 0) {
            alarmLabel.setText("");
            return;
        }
        alarmLabel.setText(String.format(Locale.US, "⏰ %02d:%02d", alarm / 60, alarm % 60));
        Calendar c = Calendar.getInstance();
        double now = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE) + c.get(Calendar.SECOND) / 60.0;
        double until = alarm - now;
        if (until < -90) until += 1440;
        if (until > DAWN_MIN) return;

        double p = until <= 0 ? 1 : 1 - until / DAWN_MIN;
        int bg = dawn(p);
        root.setBackgroundColor(bg);
        getWindow().getDecorView().setBackgroundColor(bg);
        clock.setTextColor(p < 0.55 ? lerp(0xFF606060, 0xFFFFE6C4, p / 0.55) : lerp(0xFFFFE6C4, 0xFF5A2E10, (p - 0.55) / 0.45));
        alarmLabel.setTextColor(clock.getCurrentTextColor());
        setWindowBrightness((float) Math.max(0.01, p));
        try {
            if (Settings.System.canWrite(this)) {
                int full = savedBrightness > 0 ? savedBrightness : 200;
                Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, (int) (full * p));
            }
        } catch (Exception ignored) {
        }
        if (until <= 0 && !morningShown) {
            morningShown = true;
            morning();
        }
        if (until < -60) chiming = false;
    }

    private void morning() {
        greeting.setText("Доброе утро ☀️");
        greeting.setTextColor(0xFF5A2E10);
        greeting.setVisibility(View.VISIBLE);
        greeting.setAlpha(0f);
        greeting.animate().alpha(1f).setDuration(2000).start();
        new Thread(() -> {
            String w = weather();
            if (w != null) handler.post(() -> greeting.setText("Доброе утро ☀️\n" + w));
        }).start();
        chiming = true;
        new Thread(this::chimes, "chimes").start();
    }

    private String weather() {
        try {
            HttpURLConnection con = (HttpURLConnection) new URL("https://api.open-meteo.com/v1/forecast?latitude=55.552&longitude=37.709"
                    + "&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min&timezone=Europe%2FMoscow&forecast_days=1")
                    .openConnection();
            con.setConnectTimeout(8000);
            con.setReadTimeout(8000);
            String s;
            try (InputStream in = con.getInputStream(); Scanner sc = new Scanner(in, "UTF-8").useDelimiter("\\A")) {
                s = sc.hasNext() ? sc.next() : "";
            }
            JSONObject o = new JSONObject(s);
            JSONObject cur = o.getJSONObject("current");
            int t = (int) Math.round(cur.getDouble("temperature_2m"));
            int code = cur.getInt("weather_code");
            JSONObject d = o.getJSONObject("daily");
            int hi = (int) Math.round(d.getJSONArray("temperature_2m_max").getDouble(0));
            int lo = (int) Math.round(d.getJSONArray("temperature_2m_min").getDouble(0));
            return "Видное: " + sign(t) + "°, " + sky(code) + " · днём до " + sign(hi) + "°, ночью " + sign(lo) + "°";
        } catch (Exception e) {
            return null;
        }
    }

    private static String sign(int t) {
        return t > 0 ? "+" + t : String.valueOf(t);
    }

    private static String sky(int c) {
        if (c == 0) return "ясно";
        if (c <= 2) return "малооблачно";
        if (c == 3) return "пасмурно";
        if (c <= 48) return "туман";
        if (c <= 57) return "морось";
        if (c <= 67) return "дождь";
        if (c <= 77) return "снег";
        if (c <= 82) return "ливень";
        if (c <= 86) return "снегопад";
        return "гроза";
    }

    /** Soft synthesized chimes (C-E-G-C) every few seconds, slowly getting louder. */
    private void chimes() {
        int rate = 22050;
        double[] notes = {523.25, 659.25, 783.99, 1046.5};
        int noteLen = (int) (rate * 1.6);
        short[] phrase = new short[rate * 6];
        for (int n = 0; n < notes.length; n++) {
            int start = (int) (n * rate * 0.45);
            for (int i = 0; i < noteLen && start + i < phrase.length; i++) {
                double t = i / (double) rate;
                double env = Math.exp(-t * 2.6) * Math.min(1, t * 80);
                double v = Math.sin(2 * Math.PI * notes[n] * t) + 0.25 * Math.sin(2 * Math.PI * notes[n] * 2 * t);
                int s = phrase[start + i] + (int) (v * env * 7000);
                phrase[start + i] = (short) Math.max(-32000, Math.min(32000, s));
            }
        }
        AudioTrack track;
        try {
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(phrase.length * 2).setTransferMode(AudioTrack.MODE_STREAM).build();
            track.play();
        } catch (Exception e) {
            return;
        }
        long started = System.currentTimeMillis();
        try {
            while (chiming && System.currentTimeMillis() - started < 10 * 60 * 1000L) {
                float vol = (float) Math.min(1.0, 0.08 + (System.currentTimeMillis() - started) / 120000.0);
                track.setVolume(vol);
                track.write(phrase, 0, phrase.length);
            }
        } finally {
            try {
                track.stop();
            } catch (Exception ignored) {
            }
            track.release();
        }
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
