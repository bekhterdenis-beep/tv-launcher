package ru.denis.dock;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Locale;

/** Siri-like voice screen: a glowing orb that reacts to your voice, what it heard, and the answer. */
public class VoiceActivity extends Activity implements RecognitionListener {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SpeechRecognizer sr;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private TextView heard, answer, hint;
    private OrbView orb;
    private Assistant assistant;
    private final Runnable close = this::finish;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        assistant = new Assistant(this);
        setContentView(buildUi());
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                int r = tts.setLanguage(new Locale("ru", "RU"));
                ttsReady = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
            }
        });
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
        } else {
            listen();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] res) {
        if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) listen();
        else show("Нет доступа к микрофону.", true);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        listen();
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        GradientDrawable shade = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00000000, 0x99000000, 0xE6000000});
        root.setBackground(shade);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(120), 0, dp(120), dp(36));

        answer = new TextView(this);
        answer.setTextColor(Color.WHITE);
        answer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        answer.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        answer.setGravity(Gravity.CENTER);
        answer.setLineSpacing(0, 1.1f);
        answer.setShadowLayer(dp(8), 0, dp(1), 0x99000000);
        col.addView(answer, new LinearLayout.LayoutParams(-1, -2));

        heard = new TextView(this);
        heard.setTextColor(0xB3FFFFFF);
        heard.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        heard.setGravity(Gravity.CENTER);
        heard.setPadding(0, dp(14), 0, dp(18));
        col.addView(heard, new LinearLayout.LayoutParams(-1, -2));

        orb = new OrbView(this);
        col.addView(orb, new LinearLayout.LayoutParams(dp(150), dp(150)));

        hint = new TextView(this);
        hint.setTextColor(0x80FFFFFF);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        hint.setGravity(Gravity.CENTER);
        hint.setText("«включи камин» · «режим ночь» · «открой Кинопоиск» · «погода завтра» · «найди на ютубе…»");
        hint.setPadding(0, dp(10), 0, 0);
        col.addView(hint, new LinearLayout.LayoutParams(-1, -2));

        root.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        return root;
    }

    private void listen() {
        handler.removeCallbacks(close);
        if (tts != null) tts.stop();
        answer.setText("");
        heard.setText("Говорите…");
        orb.setMode(1);
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            show("Распознавание речи на этом телевизоре недоступно.", true);
            return;
        }
        if (sr != null) sr.destroy();
        sr = SpeechRecognizer.createSpeechRecognizer(this);
        sr.setRecognitionListener(this);
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU");
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ru-RU");
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        try {
            sr.startListening(i);
        } catch (Exception e) {
            show("Микрофон занят. Попробуйте ещё раз.", true);
        }
    }

    private void show(String text, boolean closeSoon) {
        orb.setMode(2);
        answer.setAlpha(0f);
        answer.setText(text);
        answer.animate().alpha(1f).setDuration(300).start();
        if (ttsReady) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ans");
        handler.removeCallbacks(close);
        if (closeSoon) handler.postDelayed(close, Math.max(5000, text.length() * 85L));
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            finish();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            listen();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (sr != null) sr.destroy();
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }

    // ------------------------------------------------------------- RecognitionListener

    @Override public void onReadyForSpeech(Bundle params) { heard.setText("Слушаю…"); }
    @Override public void onBeginningOfSpeech() { }
    @Override public void onRmsChanged(float rmsdB) { orb.setLevel(rmsdB); }
    @Override public void onBufferReceived(byte[] buffer) { }
    @Override public void onEndOfSpeech() { orb.setMode(3); }
    @Override public void onEvent(int eventType, Bundle params) { }

    @Override
    public void onPartialResults(Bundle partial) {
        ArrayList<String> r = partial.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (r != null && !r.isEmpty() && !r.get(0).isEmpty()) heard.setText("«" + r.get(0) + "»");
    }

    @Override
    public void onResults(Bundle results) {
        ArrayList<String> r = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (r == null || r.isEmpty()) {
            show("Не расслышала. Нажмите OK или микрофон и повторите.", true);
            return;
        }
        String text = r.get(0);
        heard.setText("«" + text + "»");
        orb.setMode(3);
        assistant.handle(text, reply -> show(reply, true));
    }

    @Override
    public void onError(int error) {
        String msg;
        switch (error) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                msg = "Не расслышала. Нажмите OK или микрофон и повторите.";
                break;
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                msg = "Нет связи с сервером распознавания.";
                break;
            case SpeechRecognizer.ERROR_AUDIO:
                msg = "Микрофон пульта недоступен.";
                break;
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                msg = "Нет доступа к микрофону.";
                break;
            default:
                msg = "Не получилось распознать (код " + error + ").";
        }
        show(msg, true);
    }

    // ------------------------------------------------------------- the orb

    /** Three soft colour blobs orbiting each other; they swell with the voice. */
    static class OrbView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float level = 0, shown = 0;
        private int mode = 1; // 1 listening, 2 answering, 3 thinking
        private final long t0 = SystemClock.uptimeMillis();
        private static final int[] COLORS = {0xFF0A84FF, 0xFFBF5AF2, 0xFFFF375F, 0xFF64D2FF};

        OrbView(Context c) {
            super(c);
        }

        void setLevel(float db) {
            level = Math.max(0f, Math.min(1f, (db + 2f) / 12f));
        }

        void setMode(int m) {
            mode = m;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2;
            long t = SystemClock.uptimeMillis() - t0;
            shown += (level - shown) * 0.25f;
            float base = Math.min(w, h) * (mode == 3 ? 0.26f : 0.3f);
            float speed = mode == 3 ? 0.006f : 0.0025f;
            for (int i = 0; i < COLORS.length; i++) {
                double a = t * speed * (1 + i * 0.35) + i * Math.PI / 2;
                float r = base * (0.75f + 0.35f * shown + 0.08f * (float) Math.sin(t * 0.004 + i));
                float ox = (float) Math.cos(a) * base * 0.28f, oy = (float) Math.sin(a) * base * 0.28f;
                int col = COLORS[i];
                p.setShader(new RadialGradient(cx + ox, cy + oy, r * 1.25f,
                        new int[]{col, (col & 0x00FFFFFF) | 0x66000000, col & 0x00FFFFFF},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                c.drawCircle(cx + ox, cy + oy, r * 1.25f, p);
            }
            p.setShader(new RadialGradient(cx, cy, base * 0.6f, 0xCCFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, base * 0.6f, p);
            p.setShader(null);
            postInvalidateOnAnimation();
        }
    }
}
