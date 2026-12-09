package ru.denis.dock;

import android.app.SearchManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The TV's voice assistant: understands Russian commands and everyday questions. */
final class Assistant {

    interface Reply {
        void say(String text);
    }

    private static final Locale RU = new Locale("ru");
    private static final double LAT = 55.552, LON = 37.709;

    private static final Map<String, String> APP_ALIASES = new LinkedHashMap<>();

    static {
        APP_ALIASES.put("ютуб", "com.google.android.youtube.tv");
        APP_ALIASES.put("youtube", "com.google.android.youtube.tv");
        APP_ALIASES.put("кинопоиск", "ru.kinopoisk.tv");
        APP_ALIASES.put("иви", "ru.ivi.client");
        APP_ALIASES.put("ivi", "ru.ivi.client");
        APP_ALIASES.put("рутуб", "ru.rutube.app");
        APP_ALIASES.put("вконтакте", "com.vk.tv");
        APP_ALIASES.put("вк", "com.vk.tv");
        APP_ALIASES.put("резк", "com.falcofemoralis.hdrezkaapp");
        APP_ALIASES.put("rezka", "com.falcofemoralis.hdrezkaapp");
        APP_ALIASES.put("зону", "mobi.zona");
        APP_ALIASES.put("зона", "mobi.zona");
        APP_ALIASES.put("кион", "ru.mts.mtstv");
        APP_ALIASES.put("мтс", "ru.mts.mtstv");
        APP_ALIASES.put("винк", "ru.rt.atv.ultimate");
        APP_ALIASES.put("wink", "ru.rt.atv.ultimate");
        APP_ALIASES.put("телеграм", "org.telegram.messenger.web");
        APP_ALIASES.put("браузер", "org.mozilla.tv.firefox");
        APP_ALIASES.put("файрфокс", "org.mozilla.tv.firefox");
        APP_ALIASES.put("фаерфокс", "org.mozilla.tv.firefox");
        APP_ALIASES.put("vlc", "org.videolan.vlc");
        APP_ALIASES.put("плеер", "org.videolan.vlc");
        APP_ALIASES.put("магазин", "com.overseas.store.appstore");
        APP_ALIASES.put("аптоид", "cm.aptoidetv.pt");
    }

    private static final String[] JOKES = {
            "Телевизор сказал пульту: без тебя я как без рук. Пульт ответил: а без батареек я — как ты без розетки.",
            "Пилот спрашивает диспетчера: где я? Диспетчер: вы в Википедии, раздел «потерялись».",
            "Я хотел пошутить про Wi-Fi, но сигнал оказался слабым.",
            "Смотрю камин на экране уже час. Тепло не стало, но на душе — уютно.",
            "Программист заходит в лифт и ищет кнопку «отменить последнее действие».",
    };

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());

    Assistant(Context c) {
        ctx = c;
    }

    private static boolean has(String q, String... words) {
        for (String w : words) if (q.contains(w)) return true;
        return false;
    }

    void handle(String raw, Reply r) {
        String q = raw.toLowerCase(RU).replace('ё', 'е').trim();
        try {
            if (handleLocal(raw, q, r)) return;
        } catch (Exception e) {
            r.say("Что-то пошло не так. Попробуйте ещё раз.");
            return;
        }
        new Thread(() -> {
            String ans;
            try {
                ans = handleOnline(raw, q);
            } catch (Exception e) {
                ans = "Нет связи с интернетом, не могу ответить.";
            }
            final String fa = ans;
            main.post(() -> r.say(fa));
        }).start();
    }

    // ---------------------------------------------------------------- instant commands

    private boolean handleLocal(String raw, String q, Reply r) {
        if (q.matches("^(привет|здравствуй|добрый|доброе|хай|алло).*")) {
            int h = Integer.parseInt(new SimpleDateFormat("H", RU).format(new Date()));
            r.say((h < 6 ? "Доброй ночи" : h < 12 ? "Доброе утро" : h < 18 ? "Добрый день" : "Добрый вечер")
                    + "! Скажите, например: «включи камин» или «режим кино».");
            return true;
        }
        if (has(q, "спасибо", "благодарю")) {
            r.say("Пожалуйста! Обращайтесь.");
            return true;
        }
        if (has(q, "кто ты", "как тебя зовут", "что ты умеешь", "что умеешь", "помощь")) {
            r.say("Я помощник этого телевизора. Умею открывать приложения, включать живые обои и режимы экрана, "
                    + "менять громкость, ставить таймер сна, искать на YouTube, рассказывать погоду, курс валют и отвечать на вопросы.");
            return true;
        }
        if (has(q, "анекдот", "шутк", "пошути")) {
            r.say(JOKES[new Random().nextInt(JOKES.length)]);
            return true;
        }

        // sleep timer
        if (has(q, "отмени таймер", "отключи таймер", "не выключай")) {
            if (KeyService.instance != null) KeyService.instance.sleepIn(0);
            r.say("Таймер сна отменён.");
            return true;
        }
        Matcher sm = Pattern.compile("(выключи|выключись|отключи|усни|выключить).*через\\s+(\\d+|час|полчаса|полтора часа|минуту|два часа)\\s*(минут\\S*|час\\S*)?").matcher(q);
        if (sm.find()) {
            String n = sm.group(2), unit = sm.group(3) == null ? "" : sm.group(3);
            long min;
            switch (n) {
                case "час": min = 60; break;
                case "полчаса": min = 30; break;
                case "полтора часа": min = 90; break;
                case "два часа": min = 120; break;
                case "минуту": min = 1; break;
                default: min = Long.parseLong(n) * (unit.startsWith("час") ? 60 : 1);
            }
            if (KeyService.instance != null) {
                KeyService.instance.sleepIn(min * 60_000L);
                r.say("Хорошо, выключу телевизор через " + min + " " + plural(min, "минуту", "минуты", "минут") + ".");
            } else {
                r.say("Служба управления выключена, таймер не поставить.");
            }
            return true;
        }

        // volume
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (has(q, "громче", "прибавь", "погромче")) {
            for (int i = 0; i < 3; i++) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
            r.say("Сделала громче.");
            return true;
        }
        if (has(q, "тише", "убавь", "потише")) {
            for (int i = 0; i < 3; i++) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
            r.say("Сделала тише.");
            return true;
        }
        if (has(q, "без звука", "выключи звук", "замолчи", "отключи звук")) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI);
            r.say("Звук выключен.");
            return true;
        }
        if (has(q, "включи звук", "верни звук")) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI);
            r.say("Звук включён.");
            return true;
        }

        // screen presets
        int preset = -1;
        if (has(q, "режим", "экран")) {
            if (has(q, "ночн", "ночь")) preset = 4;
            else if (has(q, "кино", "фильм")) preset = 2;
            else if (has(q, "сон", "сна", "спать")) preset = 5;
            else if (has(q, "тепл", "вечер")) preset = 3;
            else if (has(q, "ярк", "дневн", "день")) preset = 1;
            else if (has(q, "обычн", "стандарт")) preset = 0;
        }
        if (has(q, "темнее")) preset = 4;
        if (has(q, "ярче")) preset = 1;
        if (preset >= 0) {
            if (KeyService.instance != null) {
                KeyService.instance.setPreset(preset);
                r.say("Режим «" + KeyService.NAME[preset] + "».");
            } else {
                r.say("Служба режимов экрана выключена.");
            }
            return true;
        }

        // picture mode & wallpapers
        if (has(q, "картин")) {
            home(new Intent().putExtra("picture", true));
            r.say("Включаю режим картины.");
            return true;
        }
        if (has(q, "без обоев", "убери обои", "горы без видео", "обычные обои")) {
            home(new Intent().putExtra("wall", ""));
            r.say("Вернула горы.");
            return true;
        }
        for (String[] c : Catalog.ITEMS) {
            for (String w : c[1].toLowerCase(RU).replace('ё', 'е').split("[\\s-]+")) {
                if (w.length() >= 4 && q.contains(w.substring(0, 4)) && !has(q, "ютуб", "youtube", "погод", "будет")) {
                    home(new Intent().putExtra("wall", c[3]));
                    r.say("Включаю «" + c[1] + "».");
                    return true;
                }
            }
        }

        // YouTube search
        Matcher ym = Pattern.compile("(?:найди|поищи|включи|покажи|поставь)?\\s*(?:на|в)?\\s*(?:ютубе|ютуб|youtube)\\s+(.+)").matcher(q);
        if (ym.find() && ym.group(1).trim().length() > 1) {
            String term = ym.group(1).replaceFirst("^(видео|ролик|ролики|про)\\s+", "").trim();
            Intent i = new Intent(Intent.ACTION_SEARCH);
            i.setPackage("com.google.android.youtube.tv");
            i.putExtra(SearchManager.QUERY, term);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                ctx.startActivity(i);
                r.say("Ищу на YouTube: «" + term + "».");
            } catch (Exception e) {
                r.say("YouTube не открылся.");
            }
            return true;
        }

        // home / settings
        if (has(q, "домой", "главный экран", "на главную")) {
            home(new Intent());
            r.say("Главный экран.");
            return true;
        }
        if (q.matches(".*(открой|покажи|зайди в|запусти)\\s+настройки.*")) {
            Intent i = new Intent("com.xiaomi.mitv.settings.SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                ctx.startActivity(i);
            } catch (Exception e) {
                ctx.startActivity(new Intent().setComponent(new ComponentName("com.xiaomi.mitv.settings",
                        "com.xiaomi.mitv.settings.entry.MainActivity")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
            r.say("Открываю настройки.");
            return true;
        }

        // open an app
        Matcher om = Pattern.compile("^(?:открой|запусти|включи|зайди в|покажи|давай)\\s+(.+)").matcher(q);
        String name = om.find() ? om.group(1).trim() : (q.split("\\s+").length <= 2 ? q : null);
        if (name != null) {
            String pkg = findApp(name);
            if (pkg != null) {
                launch(pkg);
                r.say("Открываю.");
                return true;
            }
        }
        return false;
    }

    private void home(Intent extras) {
        Intent i = new Intent(ctx, MainActivity.class);
        if (extras.getExtras() != null) i.putExtras(extras.getExtras());
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        ctx.startActivity(i);
    }

    private String findApp(String name) {
        for (Map.Entry<String, String> e : APP_ALIASES.entrySet()) {
            if (name.contains(e.getKey()) && installed(e.getValue())) return e.getValue();
        }
        PackageManager pm = ctx.getPackageManager();
        String best = null;
        for (String cat : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            List<ResolveInfo> l = pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(cat), 0);
            for (ResolveInfo ri : l) {
                String label = String.valueOf(ri.loadLabel(pm)).toLowerCase(RU).replace('ё', 'е');
                if (label.length() < 2) continue;
                if (name.contains(label) || label.contains(name)
                        || (name.length() >= 4 && label.startsWith(name.substring(0, 4)))) {
                    best = ri.activityInfo.packageName;
                    if (name.contains(label)) return best;
                }
            }
        }
        return best;
    }

    private boolean installed(String pkg) {
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void launch(String pkg) {
        PackageManager pm = ctx.getPackageManager();
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = pm.getLaunchIntentForPackage(pkg);
        if (i == null) return;
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
    }

    // ---------------------------------------------------------------- questions that need the internet

    private String handleOnline(String raw, String q) throws Exception {
        if (has(q, "погод", "температур", "градус", "холодно", "тепло ли", "дожд", "снег")) {
            boolean tomorrow = has(q, "завтра");
            JSONObject j = new JSONObject(get("https://api.open-meteo.com/v1/forecast?latitude=" + LAT + "&longitude=" + LON
                    + "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m"
                    + "&daily=temperature_2m_max,temperature_2m_min,weather_code,precipitation_probability_max"
                    + "&wind_speed_unit=ms&timezone=Europe%2FMoscow&forecast_days=2"));
            if (tomorrow) {
                JSONObject d = j.getJSONObject("daily");
                return "Завтра в Видном " + sky(d.getJSONArray("weather_code").getInt(1)) + ", от "
                        + Math.round(d.getJSONArray("temperature_2m_min").getDouble(1)) + " до "
                        + Math.round(d.getJSONArray("temperature_2m_max").getDouble(1)) + " градусов. Вероятность осадков "
                        + d.getJSONArray("precipitation_probability_max").getInt(1) + "%.";
            }
            JSONObject c = j.getJSONObject("current");
            return "Сейчас в Видном " + Math.round(c.getDouble("temperature_2m")) + " градусов, "
                    + sky(c.getInt("weather_code")) + ". Ощущается как " + Math.round(c.getDouble("apparent_temperature"))
                    + ", ветер " + Math.round(c.getDouble("wind_speed_10m")) + " метров в секунду.";
        }
        if (has(q, "который час", "сколько времени", "сколько время") || q.equals("время")) {
            return "Сейчас " + new SimpleDateFormat("H:mm", RU).format(new Date()) + ".";
        }
        if (has(q, "какое число", "какое сегодня", "какой сегодня день", "какая дата", "какой день")) {
            return "Сегодня " + new SimpleDateFormat("EEEE, d MMMM yyyy", RU).format(new Date()) + ".";
        }
        if (has(q, "курс", "доллар", "евро", "юан")) {
            JSONObject v = new JSONObject(get("https://www.cbr-xml-daily.ru/daily_json.js")).getJSONObject("Valute");
            return String.format(RU, "Курс ЦБ: доллар %.2f, евро %.2f, юань %.2f рубля.",
                    v.getJSONObject("USD").getDouble("Value"), v.getJSONObject("EUR").getDouble("Value"),
                    v.getJSONObject("CNY").getDouble("Value") / v.getJSONObject("CNY").getDouble("Nominal"));
        }
        String topic = q.replaceFirst("^(скажи|подскажи|расскажи|объясни)\\s+", "")
                .replaceFirst("^(мне\\s+)?(кто так(ой|ая|ие)|что так(ое|ие)|что значит|что означает|(о|об|про))\\s+", "")
                .replaceAll("[?!.]", "").trim();
        String wiki = wiki(topic);
        if (wiki != null) return wiki;
        return "Пока не знаю ответа на «" + raw + "». Попробуйте спросить иначе.";
    }

    private String wiki(String topic) throws Exception {
        if (topic.length() < 2) return null;
        JSONArray s = new JSONArray(get("https://ru.wikipedia.org/w/api.php?action=opensearch&format=json&limit=1&search="
                + URLEncoder.encode(topic, "UTF-8")));
        JSONArray titles = s.getJSONArray(1);
        if (titles.length() == 0) return null;
        String title = titles.getString(0);
        JSONObject sum = new JSONObject(get("https://ru.wikipedia.org/api/rest_v1/page/summary/"
                + URLEncoder.encode(title.replace(' ', '_'), "UTF-8").replace("+", "%20")));
        String ex = sum.optString("extract", "");
        if (ex.isEmpty()) return null;
        String[] parts = ex.split("(?<=[.!?])\\s+");
        StringBuilder out = new StringBuilder();
        for (String p : parts) {
            if (out.length() + p.length() > 330) break;
            out.append(p).append(' ');
        }
        return out.length() > 0 ? out.toString().trim() : ex.substring(0, Math.min(330, ex.length()));
    }

    private static String get(String u) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(7000);
        c.setReadTimeout(7000);
        c.setRequestProperty("User-Agent", "DockTV/1.0 (Android TV)");
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    private static String sky(int code) {
        if (code == 0) return "ясно";
        if (code <= 2) return "переменная облачность";
        if (code == 3) return "пасмурно";
        if (code == 45 || code == 48) return "туман";
        if (code >= 51 && code <= 57) return "морось";
        if (code >= 61 && code <= 67) return "дождь";
        if (code >= 71 && code <= 77) return "снег";
        if (code >= 80 && code <= 82) return "ливень";
        if (code == 85 || code == 86) return "снегопад";
        if (code >= 95) return "гроза";
        return "облачно";
    }

    private static String plural(long n, String one, String few, String many) {
        long a = n % 100, b = n % 10;
        if (a >= 11 && a <= 14) return many;
        if (b == 1) return one;
        if (b >= 2 && b <= 4) return few;
        return many;
    }
}
