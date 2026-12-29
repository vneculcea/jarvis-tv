package tv.jarvis.home;

import android.app.ActivityManager;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.os.SystemClock;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** The numbers on the screen. Works only while the home screen is in front. */
final class Stats {
    /** One answer of the weather service, for the board. */
    static final class Sky {
        String feels, wind, gust, uv;
        int humidity, wet;
        long from, rise, set, rise2;
        float[] temps, highs, lows;
        int[] rain, wets;
        String[] days, skies;
    }

    volatile Sky now;
    /** US air quality index outside, and the time to reach the internet in ms; below zero when not known. */
    volatile int aqi = -1, ping = -1;
    private static final int TEST_BYTES = 10_000_000;
    private static final String SPEED = "https://speed.cloudflare.com/__down?bytes=" + TEST_BYTES;
    private static final long WEATHER_MS = 30 * 60_000L, SPEED_MS = 2 * 3600_000L, RETRY_MS = 5 * 60_000L;

    /** Null until the first answer. */
    volatile String temp, sky, range, speed;
    /** An official weather warning, and when rain or snow is due; null when there is none. */
    volatile String warning, rain;
    volatile int code;
    volatile boolean day = true;
    /** The last speed test, 0 to 1. */
    volatile float[] curve;
    volatile String memory = "", storage = "", wifi = "";
    volatile float memoryUsed, storageUsed, wifiLevel;

    private final Context c;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Runnable tick = this::tick;
    private long weatherAt, warnAt, pingAt, speedAt, shownAt;
    private boolean on;

    private static Stats one;

    /** One for the process: Android rebuilds the screen often, and the numbers should outlive it. */
    static Stats get(Context c) {
        if (one == null) one = new Stats(c);
        return one;
    }

    private final Config k;
    private final String at;

    private Stats(Context c) {
        this.c = c.getApplicationContext();
        k = Config.get(c);
        // Two decimals: the neighbourhood, not the house.
        at = String.format(Locale.US, "latitude=%.2f&longitude=%.2f", k.lat, k.lon);
        if (k.demo) demo();
    }

    private String weatherUrl() {
        return "https://api.open-meteo.com/v1/forecast?" + at
                + "&current=temperature_2m,weather_code,is_day,apparent_temperature,relative_humidity_2m,wind_speed_10m,wind_gusts_10m,wind_direction_10m"
                + "&daily=temperature_2m_max,temperature_2m_min,weather_code,precipitation_probability_max,sunrise,sunset,uv_index_max"
                + (k.metric ? "&wind_speed_unit=kmh&temperature_unit=celsius" : "&wind_speed_unit=mph&temperature_unit=fahrenheit")
                + "&timezone=auto&forecast_days=6&hourly=temperature_2m,precipitation_probability,weather_code&timeformat=unixtime";
    }

    /** Made-up numbers, for pictures of the screen. */
    private void demo() {
        long day = 86400_000L, t = System.currentTimeMillis();
        java.util.Calendar d = java.util.Calendar.getInstance();
        d.set(java.util.Calendar.HOUR_OF_DAY, 0); d.set(java.util.Calendar.MINUTE, 0);
        temp = "68\u00b0"; sky = "PARTLY CLOUDY"; range = "H 74\u00b0   L 55\u00b0"; code = 1; aqi = 32; ping = 14;
        rain = "Rain around 9 PM  \u00b7  60%";
        speed = "420 Mbps"; memory = "0.7 GB free"; memoryUsed = .6f; storage = "4.2 GB free"; storageUsed = .5f; wifi = "Strong"; wifiLevel = .9f;
        curve = new float[41];
        for (int i = 0; i < 41; i++) curve[i] = (float) (.72 + .2 * Math.sin(i * .7) * Math.cos(i * .23)) * Math.min(1, (i + 3) / 8f);
        Sky s = new Sky();
        s.feels = "67"; s.wind = "8 mph W"; s.gust = "15 mph"; s.uv = "5"; s.humidity = 48; s.wet = 5;
        s.from = t; s.rise = d.getTimeInMillis() + 6 * 3600_000L + 42 * 60_000; s.set = d.getTimeInMillis() + 19 * 3600_000L + 18 * 60_000; s.rise2 = s.rise + day;
        s.temps = new float[25]; s.rain = new int[25];
        for (int i = 0; i < 25; i++) { s.temps[i] = 64 + 10 * (float) Math.cos((i - 3) * Math.PI / 12); s.rain[i] = i > 5 && i < 14 ? 60 - 9 * Math.abs(i - 9) : 3; }
        s.highs = new float[] {74, 71, 66, 69, 75, 78}; s.lows = new float[] {55, 54, 49, 50, 56, 59}; s.wets = new int[] {60, 20, 5, 0, 10, 15};
        s.skies = new String[] {"Part sun", "Cloudy", "Sunny", "Sunny", "Part sun", "Sunny"}; s.days = new String[6];
        for (int i = 0; i < 6; i++) s.days[i] = new java.text.SimpleDateFormat("EEE", Locale.US).format(new java.util.Date(t + i * day));
        now = s;
    }

    void start() {
        if (k.demo) return;
        on = true;
        shownAt = SystemClock.elapsedRealtime();
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 300);
    }

    void stop() {
        on = false;
        ui.removeCallbacks(tick);
    }

    private void tick() {
        ui.postDelayed(tick, 10_000);
        long now = SystemClock.elapsedRealtime();
        io.execute(this::local);
        if (k.has("network") && now >= pingAt) { pingAt = now + 30_000; io.execute(this::ping); }
        if (k.has("weather") && now >= weatherAt) { weatherAt = now + WEATHER_MS; io.execute(this::weather); }
        if (k.has("warnings") && k.us && now >= warnAt) { warnAt = now + 10 * 60_000L; io.execute(this::warnings); }
        // Not in the first moments, when the TV is busy and somebody may be about to open an app.
        if (k.has("speed") && now >= speedAt && now - shownAt > 15_000) { speedAt = now + SPEED_MS; io.execute(this::speed); }
    }

    private void local() {
        try {
            ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
            ((ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(m);
            memory = gb(m.availMem);
            memoryUsed = 1 - m.availMem / (float) m.totalMem;
            StatFs f = new StatFs(Environment.getDataDirectory().getPath());
            storage = gb(f.getAvailableBytes());
            storageUsed = 1 - f.getAvailableBytes() / (float) f.getTotalBytes();
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            NetworkCapabilities k = n == null ? null : cm.getNetworkCapabilities(n);
            if (k == null) { wifi = "Offline"; wifiLevel = 0; }
            else if (k.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) { wifi = "Wired"; wifiLevel = 1; }
            else {
                int rssi = ((WifiManager) c.getSystemService(Context.WIFI_SERVICE)).getConnectionInfo().getRssi();
                wifiLevel = Math.max(.05f, Math.min(1, (rssi + 90) / 45f));
                wifi = rssi > -58 ? "Strong" : rssi > -70 ? "Good" : "Weak";
            }
        } catch (RuntimeException e) {
            Log.w("jarvis", "stats", e);
        }
    }

    private static String gb(long b) { return String.format(Locale.US, "%.1f GB free", b / 1e9); }

    private static HttpURLConnection open(String url) throws java.io.IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(8000);
        h.setUseCaches(false);
        h.setRequestProperty("User-Agent", "jarvis-tv/1");
        h.setRequestProperty("Accept-Encoding", "identity");
        return h;
    }

    private void weather() {
        try {
            JSONObject j = new JSONObject(get(weatherUrl())), now = j.getJSONObject("current"), d = j.getJSONObject("daily");
            code = now.getInt("weather_code");
            day = now.getInt("is_day") == 1;
            sky = sky(code, day);
            range = "H " + Math.round(d.getJSONArray("temperature_2m_max").getDouble(0)) + "\u00b0   L "
                    + Math.round(d.getJSONArray("temperature_2m_min").getDouble(0)) + "\u00b0";
            temp = Math.round(now.getDouble("temperature_2m")) + "\u00b0";
            rain = rain(j.getJSONObject("hourly"), code);
            this.now = board(now, d, j.getJSONObject("hourly"));
            aqi = (int) Math.round(new JSONObject(get("https://air-quality-api.open-meteo.com/v1/air-quality?" + at + "&current=us_aqi")).getJSONObject("current").optDouble("us_aqi", -1));
        } catch (Exception e) {
            Log.w("jarvis", "no weather: " + e);
            weatherAt = SystemClock.elapsedRealtime() + RETRY_MS;
        }
    }

    private Sky board(JSONObject n, JSONObject d, JSONObject h) throws org.json.JSONException {
        Sky s = new Sky();
        s.feels = "" + Math.round(n.getDouble("apparent_temperature"));
        s.wind = Math.round(n.getDouble("wind_speed_10m")) + (k.metric ? " km/h " : " mph ") + new String[] {"N", "NE", "E", "SE", "S", "SW", "W", "NW"}[(int) Math.round(n.getDouble("wind_direction_10m") / 45) % 8];
        s.gust = Math.round(n.getDouble("wind_gusts_10m")) + (k.metric ? " km/h" : " mph");
        s.humidity = n.getInt("relative_humidity_2m");
        s.uv = "" + Math.round(d.getJSONArray("uv_index_max").optDouble(0, 0));
        s.rise = d.getJSONArray("sunrise").getLong(0) * 1000;
        s.set = d.getJSONArray("sunset").getLong(0) * 1000;
        s.rise2 = d.getJSONArray("sunrise").getLong(1) * 1000;
        org.json.JSONArray at = h.getJSONArray("time");
        int i = 0;
        while (i + 1 < at.length() && at.getLong(i + 1) * 1000 <= System.currentTimeMillis()) i++;
        int k = Math.min(25, at.length() - i);
        s.from = at.getLong(i) * 1000;
        s.temps = new float[k];
        s.rain = new int[k];
        for (int a = 0; a < k; a++) {
            s.temps[a] = (float) h.getJSONArray("temperature_2m").getDouble(i + a);
            s.rain[a] = h.getJSONArray("precipitation_probability").optInt(i + a);
        }
        s.wet = s.rain[0];
        k = d.getJSONArray("time").length();
        s.highs = new float[k]; s.lows = new float[k]; s.wets = new int[k]; s.days = new String[k]; s.skies = new String[k];
        for (int a = 0; a < k; a++) {
            s.highs[a] = (float) d.getJSONArray("temperature_2m_max").getDouble(a);
            s.lows[a] = (float) d.getJSONArray("temperature_2m_min").getDouble(a);
            s.wets[a] = d.getJSONArray("precipitation_probability_max").optInt(a);
            s.days[a] = new java.text.SimpleDateFormat("EEE", Locale.US).format(new java.util.Date(d.getJSONArray("time").getLong(a) * 1000 + 12 * 3600_000L));
            String w = sky(d.getJSONArray("weather_code").getInt(a), true);
            s.skies[a] = w.equals("PARTLY CLOUDY") ? "Part sun" : w.charAt(0) + w.substring(1).toLowerCase(Locale.US);
        }
        return s;
    }

    private void ping() {
        long t0 = System.nanoTime();
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress("1.1.1.1", 443), 3000);
            ping = (int) ((System.nanoTime() - t0) / 1_000_000);
        } catch (java.io.IOException e) { ping = -1; }
    }

    private static String get(String url) throws java.io.IOException {
        HttpURLConnection h = open(url);
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            try (InputStream in = h.getInputStream()) {
                for (int n; (n = in.read(b)) > 0 && o.size() < 1 << 19; ) o.write(b, 0, n);
            }
            return o.toString("UTF-8");
        } finally {
            h.disconnect();
        }
    }

    /** The first wet hour of the next twelve, unless it is wet already. */
    private static String rain(JSONObject h, int code) throws org.json.JSONException {
        if (code >= 51) return null;
        long now = System.currentTimeMillis() / 1000;
        for (int i = 0; i < h.getJSONArray("time").length(); i++) {
            long at = h.getJSONArray("time").getLong(i);
            int c = h.getJSONArray("weather_code").optInt(i), p = h.getJSONArray("precipitation_probability").optInt(i);
            if (at < now - 1800 || at > now + 12 * 3600 || c < 51 || p < 45) continue;
            String what = c >= 95 ? "Storms" : c >= 71 && c <= 77 || c == 85 || c == 86 ? "Snow" : "Rain";
            return what + " around " + new java.text.SimpleDateFormat("h a", Locale.US).format(new java.util.Date(at * 1000)) + "  \u00b7  " + p + "%";
        }
        return null;
    }

    /** Warnings and watches from the National Weather Service; the gravest first. */
    private void warnings() {
        try {
            org.json.JSONArray all = new JSONObject(get(String.format(Locale.US, "https://api.weather.gov/alerts/active?point=%.2f,%.2f", k.lat, k.lon))).getJSONArray("features");
            String best = null;
            int top = 0;
            for (int i = 0; i < all.length(); i++) {
                JSONObject p = all.getJSONObject(i).getJSONObject("properties");
                String level = p.optString("severity"), event = p.optString("event");
                int k = level.equals("Extreme") ? 4 : level.equals("Severe") ? 3 : level.equals("Moderate") ? 2 : 1;
                if (event.isEmpty() || k <= top || !p.optString("status").equals("Actual")) continue;
                top = k;
                best = event;
            }
            warning = best;
        } catch (Exception e) {
            Log.w("jarvis", "no warnings: " + e);
        }
    }

    private static String sky(int c, boolean day) {
        if (c == 0) return day ? "SUNNY" : "CLEAR";
        if (c <= 2) return "PARTLY CLOUDY";
        if (c == 3) return "CLOUDY";
        if (c <= 48) return "FOG";
        if (c <= 57) return "DRIZZLE";
        if (c <= 67 || c >= 80 && c <= 82) return "RAIN";
        if (c <= 77 || c == 85 || c == 86) return "SNOW";
        return "STORMS";
    }

    private void speed() {
        if (!on) { speedAt = 0; return; }
        HttpURLConnection h = null;
        try {
            h = open(SPEED);
            byte[] b = new byte[65536];
            long total = 0;
            int k = 0;
            float[] mark = new float[400];
            try (InputStream in = h.getInputStream()) {
                long t0 = System.nanoTime(), last = t0, had = 0;
                for (int n; (n = in.read(b)) > 0; ) {
                    total += n;
                    long t = System.nanoTime();
                    if (t - last > 40_000_000L && k < mark.length) {
                        mark[k++] = (total - had) * 8000f / (t - last);
                        last = t;
                        had = total;
                    }
                    if (t - t0 > 8_000_000_000L || !on) break;
                }
                float mbps = total * 8000f / (System.nanoTime() - t0);
                if (!on || total < 1_000_000) { speedAt = 0; return; }
                float top = 1;
                for (int i = 0; i < k; i++) top = Math.max(top, mark[i]);
                float[] out = new float[41];
                for (int i = 0; i < out.length; i++) {
                    float at = i * Math.max(0, k - 1) / 40f;
                    int a = (int) at, z = Math.min(k - 1, a + 1);
                    out[i] = k == 0 ? .5f : (mark[a] + (mark[z] - mark[a]) * (at - a)) / top;
                }
                curve = out;
                speed = Math.round(mbps) + " Mbps";
                Log.i("jarvis", "speed " + speed);
            }
        } catch (Exception e) {
            Log.w("jarvis", "no speed test: " + e);
            speedAt = SystemClock.elapsedRealtime() + RETRY_MS;
        } finally {
            if (h != null) h.disconnect();
        }
    }
}
