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
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Siri-like voice screen. Speech is recognised on the TV itself with Vosk (no Google services
 * needed, works offline); the Russian model (~45 MB) is downloaded once on first use.
 */
public class VoiceActivity extends Activity {

    private static final String MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip";
    private static Model model;
    private static boolean loading = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private TextView heard, answer, hint;
    private OrbView orb;
    private Assistant assistant;
    private boolean handled = false;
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
                new int[]{0x55000000, 0xCC05070C, 0xF205070C});
        root.setBackground(shade);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(120), 0, dp(120), dp(40));

        answer = new TextView(this);
        answer.setTextColor(Color.WHITE);
        answer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        answer.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        answer.setGravity(Gravity.CENTER);
        answer.setLineSpacing(0, 1.1f);
        col.addView(answer, new LinearLayout.LayoutParams(-1, -2));

        heard = new TextView(this);
        heard.setTextColor(0xB3FFFFFF);
        heard.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        heard.setGravity(Gravity.CENTER);
        heard.setPadding(0, dp(14), 0, dp(18));
        col.addView(heard, new LinearLayout.LayoutParams(-1, -2));

        orb = new OrbView(this);
        col.addView(orb, new LinearLayout.LayoutParams(dp(170), dp(170)));

        hint = new TextView(this);
        hint.setTextColor(0x80FFFFFF);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        hint.setGravity(Gravity.CENTER);
        hint.setText("«включи камин» · «режим ночь» · «открой Кинопоиск» · «погода завтра» · «найди на ютубе…»");
        hint.setPadding(0, dp(12), 0, 0);
        col.addView(hint, new LinearLayout.LayoutParams(-1, -2));

        root.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        return root;
    }

    // ------------------------------------------------------------- model

    private File modelDir() {
        return new File(getFilesDir(), "vosk-ru");
    }

    private void ensureModel(Runnable then) {
        if (model != null) {
            then.run();
            return;
        }
        if (loading) return;
        loading = true;
        orb.setMode(3);
        new Thread(() -> {
            try {
                File dir = modelDir();
                if (!new File(dir, ".ready").exists()) {
                    post("Подготавливаю распознавание речи (только первый раз)…");
                    boolean ok = false;
                    try {
                        String[] list = getAssets().list("model-ru");
                        if (list != null && list.length > 0) {
                            deleteRec(dir);
                            copyAssets("model-ru", dir);
                            new File(dir, ".ready").createNewFile();
                            ok = true;
                        }
                    } catch (Exception ignored) {
                    }
                    if (!ok) {
                        post("Загружаю модель распознавания речи (один раз, ~45 МБ)…");
                        downloadModel(dir);
                    }
                }
                post("Готовлю распознавание…");
                model = new Model(dir.getAbsolutePath());
                handler.post(() -> {
                    loading = false;
                    then.run();
                });
            } catch (Exception e) {
                handler.post(() -> {
                    loading = false;
                    show("Не удалось загрузить модель речи: " + e.getMessage(), true);
                });
            }
        }).start();
    }

    private void post(String s) {
        handler.post(() -> heard.setText(s));
    }

    private void downloadModel(File dir) throws Exception {
        File zip = new File(getCacheDir(), "vosk-ru.zip");
        HttpURLConnection c = (HttpURLConnection) new URL(MODEL_URL).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        long total = c.getContentLengthLong();
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(zip)) {
            byte[] buf = new byte[128 * 1024];
            long got = 0, last = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                got += n;
                long now = SystemClock.uptimeMillis();
                if (total > 0 && now - last > 700) {
                    last = now;
                    post("Загружаю модель речи: " + (got * 100 / total) + "%");
                }
            }
        }
        post("Распаковываю модель…");
        deleteRec(dir);
        dir.mkdirs();
        try (ZipInputStream zin = new ZipInputStream(new java.io.FileInputStream(zip))) {
            ZipEntry e;
            byte[] buf = new byte[64 * 1024];
            while ((e = zin.getNextEntry()) != null) {
                String name = e.getName();
                int slash = name.indexOf('/');
                if (slash < 0) continue;
                String rel = name.substring(slash + 1);
                if (rel.isEmpty()) continue;
                File f = new File(dir, rel);
                if (e.isDirectory()) {
                    f.mkdirs();
                    continue;
                }
                f.getParentFile().mkdirs();
                try (OutputStream o = new FileOutputStream(f)) {
                    int n;
                    while ((n = zin.read(buf)) > 0) o.write(buf, 0, n);
                }
            }
        }
        zip.delete();
        new File(dir, ".ready").createNewFile();
    }

    private void copyAssets(String path, File out) throws Exception {
        String[] kids = getAssets().list(path);
        if (kids == null || kids.length == 0) {
            out.getParentFile().mkdirs();
            try (InputStream in = getAssets().open(path); OutputStream o = new FileOutputStream(out)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            }
            return;
        }
        out.mkdirs();
        for (String k : kids) copyAssets(path + "/" + k, new File(out, k));
    }

    private static void deleteRec(File f) {
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) deleteRec(x);
        f.delete();
    }

    // ------------------------------------------------------------- listening

    private volatile boolean recording = false;
    private Thread recThread;

    private void listen() {
        handler.removeCallbacks(close);
        if (tts != null) tts.stop();
        answer.setText("");
        handled = false;
        ensureModel(() -> {
            stopSpeech();
            heard.setText("Говорите…");
            orb.setMode(1);
            recording = true;
            recThread = new Thread(this::recordLoop, "voice-rec");
            recThread.start();
        });
    }

    /** Own capture loop: the remote's mic needs a moment to start streaming, so empty reads are tolerated. */
    private void recordLoop() {
        int[] sources = {MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.DEFAULT, MediaRecorder.AudioSource.CAMCORDER};
        int rate = 16000;
        int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int bufSize = Math.max(min, 8192);
        short[] buf = new short[2048];
        Recognizer rec = null;
        String lastPartial = "";
        String usedSource = "";
        try {
            rec = new Recognizer(model, rate);
            long deadline = SystemClock.uptimeMillis() + 10000;
            long lastVoice = 0;
            boolean gotAudio = false;
            for (int si = 0; si < sources.length && recording && !gotAudio; si++) {
                AudioRecord ar;
                try {
                    ar = new AudioRecord(sources[si], rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
                    if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                        ar.release();
                        continue;
                    }
                    ar.startRecording();
                } catch (Exception e) {
                    continue;
                }
                usedSource = String.valueOf(sources[si]);
                long tryUntil = SystemClock.uptimeMillis() + 2500;
                try {
                    while (recording) {
                        long now = SystemClock.uptimeMillis();
                        int n = ar.read(buf, 0, buf.length);
                        if (n <= 0) {
                            if (!gotAudio && now > tryUntil) break;
                            SystemClock.sleep(15);
                            continue;
                        }
                        long sum = 0;
                        for (int i = 0; i < n; i++) sum += Math.abs(buf[i]);
                        float level = sum / (float) n;
                        if (level > 1) gotAudio = true;
                        else if (!gotAudio && now > tryUntil) break;
                        if (level > 400) {
                            lastVoice = now;
                            handler.post(orb::kick);
                        }
                        if (rec.acceptWaveForm(buf, n)) {
                            String t = field(rec.getResult(), "text");
                            if (!t.isEmpty()) {
                                final String fin = t;
                                handler.post(() -> finishWith(fin));
                                return;
                            }
                        } else {
                            String p = field(rec.getPartialResult(), "partial");
                            if (!p.isEmpty() && !p.equals(lastPartial)) {
                                lastPartial = p;
                                final String pp = p;
                                handler.post(() -> heard.setText("«" + pp + "»"));
                            }
                        }
                        if (now > deadline) break;
                        if (!lastPartial.isEmpty() && lastVoice > 0 && now - lastVoice > 1500) break;
                    }
                } finally {
                    try { ar.stop(); } catch (Exception ignored) { }
                    ar.release();
                }
            }
            if (!recording) return;
            String t = field(rec.getFinalResult(), "text");
            if (!t.isEmpty()) {
                final String fin = t;
                handler.post(() -> finishWith(fin));
            } else if (!gotAudio) {
                handler.post(() -> show("Микрофон пульта не передаёт звук. Попробуйте держать кнопку микрофона нажатой, пока говорите.", true));
            } else {
                handler.post(() -> show("Не расслышала. Нажмите микрофон и повторите.", true));
            }
        } catch (Exception e) {
            final String m = e.getMessage();
            handler.post(() -> show("Ошибка микрофона: " + m, true));
        } finally {
            if (rec != null) rec.close();
            android.util.Log.i("DockVoice", "loop end source=" + usedSource);
        }
    }

    private void stopSpeech() {
        recording = false;
    }

    private static String field(String json, String key) {
        try {
            return new JSONObject(json).optString(key, "").trim();
        } catch (Exception e) {
            return "";
        }
    }

    private void finishWith(String text) {
        if (handled) return;
        handled = true;
        stopSpeech();
        heard.setText("«" + text + "»");
        orb.setMode(3);
        assistant.handle(text, reply -> show(reply, true));
    }

    private void show(String text, boolean closeSoon) {
        stopSpeech();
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
        stopSpeech();
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }

    // ------------------------------------------------------------- the orb

    /** Soft colour blobs orbiting each other; they swell while you speak. */
    static class OrbView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float level = 0, shown = 0;
        private int mode = 1; // 1 listening, 2 answering, 3 thinking
        private final long t0 = SystemClock.uptimeMillis();
        private static final int[] COLORS = {0xFF0A84FF, 0xFFBF5AF2, 0xFFFF375F, 0xFF30D5C8};

        OrbView(Context c) {
            super(c);
        }

        void kick() {
            level = 1f;
        }

        void setMode(int m) {
            mode = m;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2;
            long t = SystemClock.uptimeMillis() - t0;
            level *= 0.94f;
            shown += (level - shown) * 0.2f;
            float breathe = mode == 1 ? 0.12f * (float) Math.sin(t * 0.004) : 0f;
            float base = Math.min(w, h) * (mode == 3 ? 0.24f : 0.28f) * (1f + breathe + 0.3f * shown);
            float speed = mode == 3 ? 0.007f : 0.0028f;
            for (int i = 0; i < COLORS.length; i++) {
                double a = t * speed * (1 + i * 0.4) + i * Math.PI / 2;
                float r = base * (0.85f + 0.1f * (float) Math.sin(t * 0.005 + i));
                float ox = (float) Math.cos(a) * base * 0.35f, oy = (float) Math.sin(a) * base * 0.35f;
                int col = COLORS[i];
                p.setShader(new RadialGradient(cx + ox, cy + oy, r,
                        new int[]{col, (col & 0x00FFFFFF) | 0x99000000, col & 0x00FFFFFF},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                c.drawCircle(cx + ox, cy + oy, r, p);
            }
            p.setShader(new RadialGradient(cx, cy, base * 0.35f, 0x99FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, base * 0.35f, p);
            p.setShader(null);
            postInvalidateOnAnimation();
        }
    }
}
