package ru.denis.dock;

import android.accessibilityservice.AccessibilityService;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.text.TextUtils;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.Calendar;
import java.util.Map;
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

    /** Raw scan codes of this Xiaomi remote: the right-hand button sends KEY_COMPOSE, the mic sends KEY_F5. */
    private static final int SCAN_RIGHT_BUTTON = 127;
    private static final int SCAN_MIC = 63;

    static KeyService instance;
    private LinearLayout msgStack;
    private boolean msgShown = false;
    private Runnable sleepTask;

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
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        current = prefs().getInt("preset", 0);
        addFilter();
        apply(current, false);
        startExtras();
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("screen", MODE_PRIVATE);
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN) touched();
        Log.d(TAG, "key code=" + e.getKeyCode() + " scan=" + e.getScanCode() + " action=" + e.getAction());
        boolean mic = e.getScanCode() == SCAN_MIC || e.getKeyCode() == KeyEvent.KEYCODE_VOICE_ASSIST
                || e.getKeyCode() == KeyEvent.KEYCODE_SEARCH;
        if (mic) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                Intent i = new Intent(this, VoiceActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                startActivity(i);
            }
            return true;
        }
        boolean right = e.getScanCode() == SCAN_RIGHT_BUTTON || e.getKeyCode() == KeyEvent.KEYCODE_MENU;
        if (!right) return false;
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

    /** Called by the voice assistant. */
    void setPreset(int p) {
        current = Math.max(0, Math.min(NAME.length - 1, p));
        apply(current, true);
        showHud();
    }

    /** Sleep timer: after the delay the TV goes to standby (screen lock = standby on TV). */
    void sleepIn(long ms) {
        if (sleepTask != null) handler.removeCallbacks(sleepTask);
        if (ms <= 0) {
            sleepTask = null;
            return;
        }
        sleepTask = () -> {
            try {
                performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
            } catch (Exception ex) {
                Log.w(TAG, "sleep", ex);
            }
        };
        handler.postDelayed(sleepTask, ms);
    }

    // ------------------------------------------------------------- message cards

    /** A notification card in the top-right corner, over any app or film. */
    void showMessage(String app, Drawable appIcon, Drawable avatar, String title, String text, String account) {
        if (NightActivity.active) return; // keep the bedroom dark
        handler.post(() -> {
            if (msgStack == null) {
                msgStack = new LinearLayout(this);
                msgStack.setOrientation(LinearLayout.VERTICAL);
            }
            if (!msgShown) {
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP | Gravity.END;
                lp.x = dp(28);
                lp.y = dp(28);
                try {
                    wm.addView(msgStack, lp);
                    msgShown = true;
                } catch (Exception ex) {
                    Log.w(TAG, "msg", ex);
                    return;
                }
            }
            while (msgStack.getChildCount() >= 3) msgStack.removeViewAt(0);
            View card = buildCard(app, appIcon, avatar, title, text, account);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(470), -2);
            clp.bottomMargin = dp(10);
            msgStack.addView(card, clp);
            card.setTranslationX(dp(500));
            card.setAlpha(0f);
            card.animate().translationX(0).alpha(1f).setDuration(420)
                    .setInterpolator(new OvershootInterpolator(0.8f)).start();
            handler.postDelayed(() -> card.animate().translationX(dp(500)).alpha(0f).setDuration(350)
                    .withEndAction(() -> {
                        msgStack.removeView(card);
                        if (msgStack.getChildCount() == 0 && msgShown) {
                            try {
                                wm.removeView(msgStack);
                            } catch (Exception ignored) {
                            }
                            msgShown = false;
                        }
                    }).start(), 8000);
        });
    }

    private View buildCard(String app, Drawable appIcon, Drawable avatar, String title, String text, String account) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setPadding(dp(16), dp(14), dp(18), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF02A2A2E);
        bg.setCornerRadius(dp(22));
        bg.setStroke(dp(1), 0x26FFFFFF);
        card.setBackground(bg);
        card.setElevation(dp(10));

        FrameLayout pic = new FrameLayout(this);
        ImageView av = new ImageView(this);
        av.setImageDrawable(avatar != null ? avatar : appIcon);
        av.setScaleType(ImageView.ScaleType.CENTER_CROP);
        av.setClipToOutline(true);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0xFF3A3A3C);
        av.setBackground(circle);
        pic.addView(av, new FrameLayout.LayoutParams(dp(56), dp(56)));
        if (avatar != null && appIcon != null) {
            ImageView badge = new ImageView(this);
            badge.setImageDrawable(appIcon);
            FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.BOTTOM | Gravity.END);
            pic.addView(badge, bl);
        }
        card.addView(pic, new LinearLayout.LayoutParams(dp(60), dp(60)));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), 0, 0, 0);
        TextView head = new TextView(this);
        head.setText((app + (TextUtils.isEmpty(account) ? "" : "  ·  " + account) + "  ·  сейчас").toUpperCase());
        head.setTextColor(0x99FFFFFF);
        head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        head.setLetterSpacing(0.05f);
        col.addView(head);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(0, dp(3), 0, 0);
        col.addView(t);
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextColor(0xD9FFFFFF);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setMaxLines(2);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setPadding(0, dp(2), 0, 0);
        col.addView(b);
        card.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        return card;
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


    // ================================================================ smart sleep + phone remote

    private HomeServer server;
    private long lastKeyAt = SystemClock.uptimeMillis();
    private boolean sleepWarn = false;
    private View warnCard;
    private int savedVol = -1;
    private ValueAnimator volFade;

    private final Runnable sleepCheck = new Runnable() {
        @Override
        public void run() {
            checkSleep();
            handler.postDelayed(this, 60000);
        }
    };

    private AudioManager audio() {
        return (AudioManager) getSystemService(AUDIO_SERVICE);
    }

    private void startExtras() {
        if (server == null) {
            server = new HomeServer(this::onHttp);
            server.start();
        }
        handler.removeCallbacks(sleepCheck);
        handler.postDelayed(sleepCheck, 60000);
    }

    /** Fell asleep in front of a film: late evening, sound playing, no button for 30 minutes. */
    private void checkSleep() {
        if (sleepWarn || NightActivity.active) return;
        if (!prefs().getBoolean("smart_sleep", true)) return;
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (!(h >= 22 || h < 6)) return;
        AudioManager am = audio();
        if (!am.isMusicActive()) return;
        if (SystemClock.uptimeMillis() - lastKeyAt < 30 * 60000L) return;
        startSleepWarn(am);
    }

    private void startSleepWarn(AudioManager am) {
        sleepWarn = true;
        savedVol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(28), dp(20), dp(28), dp(20));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE6141824);
        bg.setCornerRadius(dp(22));
        card.setBackground(bg);
        TextView t1 = new TextView(this);
        t1.setText("😴  Похоже, вы уснули");
        t1.setTextColor(Color.WHITE);
        t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        t1.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        TextView t2 = new TextView(this);
        t2.setText("Через минуту выключу звук и включу ночные часы.\nНажмите любую кнопку, чтобы смотреть дальше.");
        t2.setTextColor(0xB3FFFFFF);
        t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t2.setPadding(0, dp(8), 0, 0);
        card.addView(t1);
        card.addView(t2);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(60);
        try {
            wm.addView(card, lp);
            warnCard = card;
            card.setAlpha(0f);
            card.animate().alpha(1f).setDuration(500).start();
        } catch (Exception ex) {
            Log.w(TAG, "warn", ex);
        }
        final int from = savedVol;
        volFade = ValueAnimator.ofInt(from, 0);
        volFade.setDuration(60000);
        volFade.addUpdateListener(a -> {
            if (sleepWarn) am.setStreamVolume(AudioManager.STREAM_MUSIC, (Integer) a.getAnimatedValue(), 0);
        });
        volFade.addListener(new android.animation.AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(android.animation.Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (!cancelled && sleepWarn) finishSleep(am);
            }
        });
        volFade.start();
    }

    private void removeWarn() {
        if (warnCard != null) {
            try {
                wm.removeView(warnCard);
            } catch (Exception ignored) {
            }
            warnCard = null;
        }
    }

    private void finishSleep(AudioManager am) {
        sleepWarn = false;
        removeWarn();
        mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE);
        Intent i = new Intent(this, NightActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
        final int v = savedVol;
        handler.postDelayed(() -> am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0), 3000);
    }

    private void cancelSleep() {
        sleepWarn = false;
        if (volFade != null) volFade.cancel();
        removeWarn();
        if (savedVol >= 0) audio().setStreamVolume(AudioManager.STREAM_MUSIC, savedVol, 0);
    }

    private void mediaKey(int code) {
        AudioManager am = audio();
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }

    private void touched() {
        lastKeyAt = SystemClock.uptimeMillis();
        if (sleepWarn) cancelSleep();
    }

    private String onHttp(String path, Map<String, String> q) {
        handler.post(this::touched);
        switch (path) {
            case "/k": {
                String c = q.get("c");
                handler.post(() -> remoteKey(c == null ? "" : c));
                return "ok";
            }
            case "/preset": {
                int p = 0;
                try {
                    p = Integer.parseInt(q.get("i"));
                } catch (Exception ignored) {
                }
                final int fp = p;
                handler.post(() -> setPreset(fp));
                return "Режим: " + NAME[Math.max(0, Math.min(NAME.length - 1, p))];
            }
            case "/night":
                handler.post(() -> {
                    Intent i = new Intent(this, NightActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                });
                return "Ночь 🌙";
            case "/open": {
                String app = q.get("app");
                handler.post(() -> openApp("music".equals(app) ? "ru.yandex.music" : "com.google.android.youtube.tv"));
                return "ok";
            }
            case "/send":
                return send(q.containsKey("body") ? q.get("body") : q.get("t"));
            default:
                return "?";
        }
    }

    private void openApp(String pkg) {
        Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) return;
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    private String send(String raw) {
        if (raw == null) return "Пусто";
        String t = raw.trim();
        if (t.isEmpty()) return "Пусто";
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?:youtu\\.be/|v=|/shorts/|/live/|/embed/)([A-Za-z0-9_-]{11})").matcher(t);
        if (m.find()) {
            String id = m.group(1);
            handler.post(() -> {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=" + id));
                i.setPackage("com.google.android.youtube.tv");
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    startActivity(i);
                } catch (Exception e) {
                    i.setPackage(null);
                    startActivity(i);
                }
            });
            return "▶️ Включаю на телеке";
        }
        if (t.startsWith("http://") || t.startsWith("https://")) {
            handler.post(() -> {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(t));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    startActivity(i);
                } catch (Exception ignored) {
                }
            });
            return "Открываю ссылку";
        }
        handler.post(() -> {
            if (!typeIntoFocused(t)) {
                Intent i = new Intent(Intent.ACTION_SEARCH);
                i.setPackage("com.google.android.youtube.tv");
                i.putExtra("query", t);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    startActivity(i);
                } catch (Exception ignored) {
                }
            }
        });
        return "🔎 " + t;
    }

    private AccessibilityNodeInfo focused() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        AccessibilityNodeInfo f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (f == null) f = firstFocusable(root, 0);
        return f;
    }

    private AccessibilityNodeInfo firstFocusable(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 30) return null;
        if (n.isFocusable() && n.isVisibleToUser()) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = firstFocusable(n.getChild(i), depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    private boolean typeIntoFocused(String text) {
        AccessibilityNodeInfo f = focused();
        if (f == null || !f.isEditable()) return false;
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        return f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
    }

    private void remoteKey(String c) {
        AudioManager am = audio();
        switch (c) {
            case "back":
                performGlobalAction(GLOBAL_ACTION_BACK);
                return;
            case "home":
                performGlobalAction(GLOBAL_ACTION_HOME);
                return;
            case "volup":
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
                return;
            case "voldown":
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
                return;
            case "mute":
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI);
                return;
            case "play":
                mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                return;
            default:
                break;
        }
        AccessibilityNodeInfo f = focused();
        if (f == null) return;
        if (c.equals("ok")) {
            AccessibilityNodeInfo n = f;
            for (int i = 0; i < 6 && n != null; i++) {
                if (n.isClickable() && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
                n = n.getParent();
            }
            return;
        }
        int dir = c.equals("up") ? View.FOCUS_UP : c.equals("down") ? View.FOCUS_DOWN
                : c.equals("left") ? View.FOCUS_LEFT : View.FOCUS_RIGHT;
        if (!f.isFocused()) {
            f.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            return;
        }
        AccessibilityNodeInfo next = f.focusSearch(dir);
        if (next != null && next.performAction(AccessibilityNodeInfo.ACTION_FOCUS)) return;
        AccessibilityNodeInfo p = f.getParent();
        for (int i = 0; i < 8 && p != null; i++) {
            if (p.isScrollable()) {
                p.performAction(dir == View.FOCUS_UP || dir == View.FOCUS_LEFT
                        ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                return;
            }
            p = p.getParent();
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
        instance = null;
        if (server != null) server.stop();
        handler.removeCallbacks(sleepCheck);
        try {
            if (filter != null) wm.removeView(filter);
        } catch (Exception ignored) {
        }
        super.onDestroy();
    }
}
