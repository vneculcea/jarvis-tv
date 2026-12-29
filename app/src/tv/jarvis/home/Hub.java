package tv.jarvis.home;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Reads the house's state from Home Assistant and changes nothing there, but for the driveway picture it leaves for
 * the owner's AI Task entity and takes away again ({@link Eye}). It is linked once, by signing in to Home Assistant on
 * a phone or computer at the address the TV shows until then. Only this app holds the key; it can be revoked in the
 * Home Assistant profile, under Security.
 */
final class Hub {
    private static final int PORT = 8765;
    private static final long OPEN_MS = 45 * 60_000L, POLL_MS = 15_000, DAY_MS = 10 * 60_000L;

    /** False until Home Assistant has answered; then the rest is real. */
    volatile boolean live;
    volatile int lights;
    /** One bit per light that is on, in a fixed order. */
    volatile long lit;
    /** Null when there is no garage door to ask. */
    volatile Boolean garageOpen;
    /** Whether the owner is home, by the phone; null when that is not known. */
    volatile Boolean home;
    /** What stands open or moves, worth orange. */
    volatile List<String> notes = Collections.emptyList();
    /** Time and title of what is left today; null without a calendar. */
    volatile List<String[]> today;

    private final SharedPreferences keep;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Runnable tick = this::tick;
    private volatile String token;
    private volatile long tokenUntil;
    private long dayAt;
    private boolean on, demo;
    private volatile ServerSocket door;

    // ---- for the board ----
    private final Config k;
    /** Inside, or below -90 when not known. */
    volatile float inTemp = -99, inHumidity = -99, co2Now = -99, voc = -99;
    volatile String vocUnit = "", song = "";
    private volatile String co2Id = "";
    /** Why Home Assistant cannot be read, in a few words, or null. */
    volatile String trouble;
    private final java.util.Map<String, String> vals = new java.util.concurrent.ConcurrentHashMap<>();
    volatile String thermostat = "", thermoSet = "";
    /** Carbon dioxide inside over the last day. */
    volatile float[] co2;
    private long pastAt;

    /** The state of a sensor, or null. */
    String val(String id) { return vals.get(id); }

    private final java.util.Set<String> watched = new java.util.HashSet<>(), switched = new java.util.HashSet<>();

    private void past() throws IOException, JSONException {
        if (co2Id.isEmpty()) return;
        String from = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(new Date(System.currentTimeMillis() - 86400_000L));
        JSONArray h = new JSONArray(call("/api/history/period/" + Uri.encode(from) + "?filter_entity_id=" + co2Id + "&minimal_response&no_attributes", null, token));
        if (h.length() == 0) return;
        List<Float> v = new ArrayList<>();
        for (int i = 0; i < h.getJSONArray(0).length(); i++) {
            double d = h.getJSONArray(0).getJSONObject(i).optDouble("state", Double.NaN);
            if (!Double.isNaN(d)) v.add((float) d);
        }
        if (v.size() < 2) return;
        float[] o = new float[Math.min(96, v.size())];
        for (int i = 0; i < o.length; i++) o[i] = v.get(i * (v.size() - 1) / (o.length - 1));
        co2 = o;
    }

    private static Hub one;

    static Hub get(Context c) {
        if (one == null) one = new Hub(c.getApplicationContext());
        return one;
    }

    private Hub(Context c) {
        k = Config.get(c);
        cars = k.cars();
        for (String[] a : activity()) watched.add(a[1]);
        for (int i = 0; i < k.list("switches").length(); i++) switched.add(k.list("switches").optString(i));
        keep = c.getSharedPreferences("hub", Context.MODE_PRIVATE);
        // The key belongs to one Home Assistant and must not be shown to another.
        if (!String.valueOf(k.home).equals(keep.getString("at", ""))) keep.edit().clear().putString("at", String.valueOf(k.home)).commit();
        if (k.demo) demo();
        try { seen = new JSONObject(keep.getString("seen", "")); } catch (JSONException e) { seen = null; }
        place();
        c.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) {
                if (i.hasExtra("sky")) Stats.get(x).code = i.getIntExtra("sky", 0);
                else new Thread(Hub.this::link, "link").start();
            }
        }, new IntentFilter("tv.jarvis.home.LINK"), android.Manifest.permission.DUMP, null);
    }

    // ---- the driveway ----

    private final Config.Car[] cars;
    /** What the camera last saw: car0, car0_end and so on; null before the first look. */
    private JSONObject seen;
    private String motion = "";
    private long lookedAt = -LOOK_MS;
    private volatile long lookAfter;
    private static final long LOOK_MS = 10 * 60_000L, SETTLE_MS = 45_000;
    private final Eye eye = new Eye();
    private android.view.ViewGroup stage;

    /** Where each car stands: shown, x, z, cosine and sine of its heading, model; in the owner's order. */
    float[][] park = {};

    /** On the UI thread, when what is known has changed. */
    private void place() {
        float[][] p = new float[cars.length][];
        int left = 0, right = 0, inside = 0, street = 0;
        for (int i = 0; i < p.length; i++) {
            Config.Car c = cars[i];
            String at = c.at;
            float turn = 1;
            if (seen != null && k.has("driveway")) {
                // The camera looks out to the street, so its left is the right-hand side seen from there.
                String side = seen.optString("car" + i);
                if (side.equals("left") || side.equals("right")) {
                    at = side.equals("left") ? "right" : "left";
                    if (seen.optString("car" + i + "_end").equals("front")) turn = -1;
                } else if (!at.equals("garage")) at = "gone"; // one kept in the garage is in there when not outside
            }
            if (c.follows && live && Boolean.FALSE.equals(home)) at = "gone";
            if (at.equals("garage") && inside > 1) at = "left";
            if (at.equals("garage")) p[i] = new float[] {1, inside++ == 0 ? 22.6f : 14.9f, -10.4f, 1, 0, c.model};
            else if (at.equals("street")) p[i] = new float[] {1, 42 + 19 * street++, 30, 0, -1, c.model};
            else if (at.equals("gone")) p[i] = new float[] {0, 0, 0, 1, 0, c.model};
            else p[i] = new float[] {1, at.equals("right") ? 22.9f : 14.7f, 11 + 17 * (at.equals("right") ? right++ : left++), turn, 0, c.model};
        }
        park = p;
    }

    /** A look on arriving, and one a little after the camera sees something move; at most one in ten minutes. */
    private void maybeLook() {
        long now = SystemClock.elapsedRealtime();
        if (!on || !k.has("driveway") || cars.length == 0 || stage == null || demo || now < lookAfter || now - lookedAt < LOOK_MS) return;
        lookedAt = now;
        lookAfter = 0; // unless it works, again in ten minutes
        Log.i("jarvis", "driveway: looking");
        eye.look(stage, k.home, token, k, where -> {
            Log.i("jarvis", "driveway: " + where);
            seen = where;
            // Without a motion sensor to go by, again in half an hour.
            lookAfter = k.id("motion").isEmpty() ? SystemClock.elapsedRealtime() + 30 * 60_000L : Long.MAX_VALUE;
            keep.edit().putString("seen", where.toString()).apply();
            place();
        });
    }

    void start(android.view.ViewGroup stage) {
        this.stage = stage;
        if (SystemClock.elapsedRealtime() - lookedAt >= LOOK_MS) lookAfter = 0;
        start();
    }

    void start() { on = true; ui.removeCallbacks(tick); ui.postDelayed(tick, 800); }

    void stop() { on = false; eye.close(); stage = null; ui.removeCallbacks(tick); }

    private void tick() {
        if (!on || demo || k.home == null) return;
        ui.postDelayed(tick, POLL_MS);
        if (linked()) io.execute(this::read);
        else if (!offered) { offered = true; new Thread(this::link, "link").start(); }
    }

    private void demo() {
        demo = true;
        lit = 0b10000111; garageOpen = false; home = true;
        notes = new ArrayList<>();
        today = new ArrayList<>();
        today.add(new String[] {"6:30 PM", "Dinner with friends"});
        thermostat = "Idle"; thermoSet = "Set to 70\u00b0"; inTemp = 71; inHumidity = 44; co2Now = 640; voc = 210; vocUnit = "\u00b5g/m\u00b3";
        float[] o = new float[96];
        for (int i = 0; i < 96; i++) o[i] = (float) (640 + 190 * Math.sin(i / 11.0) + 40 * Math.sin(i / 2.7));
        co2 = o;
        song = "Sample Song  \u00b7  Sample Artist";
        long t = System.currentTimeMillis();
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US);
        vals.put("sensor.front", f.format(new Date(t - 42 * 60_000L)));
        vals.put("sensor.drive", f.format(new Date(t - 12 * 60_000L)));
        live = true;
    }

    /** Rows of the board that tell when something last happened: name and entity. */
    List<String[]> activity() {
        List<String[]> o = new ArrayList<>();
        if (demo) {
            o.add(new String[] {"Front door activity", "sensor.front"});
            o.add(new String[] {"Driveway activity", "sensor.drive"});
        } else if (k.has("activity")) for (int i = 0; i < k.list("activity").length() && o.size() < 2; i++) {
            JSONObject a = k.list("activity").optJSONObject(i);
            if (a != null) o.add(new String[] {a.optString("name"), a.optString("id")});
        }
        return o;
    }

    /** Where to go on a phone to link, or null. */
    String address() {
        if (door == null) return null;
        try {
            for (java.net.NetworkInterface n : Collections.list(java.net.NetworkInterface.getNetworkInterfaces()))
                for (InetAddress a : Collections.list(n.getInetAddresses()))
                    if (a instanceof java.net.Inet4Address && a.isSiteLocalAddress()) return "http://" + a.getHostAddress() + ":" + PORT;
        } catch (IOException e) { Log.w("jarvis", "no address"); }
        return null;
    }

    // ---- reading ----

    private boolean offered;
    boolean linked() { return keep.contains("refresh"); }

    /** A key that is good for two minutes at least. Not on the UI thread. */
    synchronized String fresh() throws IOException, JSONException {
        if (SystemClock.elapsedRealtime() > tokenUntil) {
            JSONObject j = new JSONObject(call("/auth/token", "grant_type=refresh_token&refresh_token="
                    + Uri.encode(keep.getString("refresh", "")) + "&client_id=" + Uri.encode(keep.getString("client", "")), null));
            token = j.getString("access_token");
            tokenUntil = SystemClock.elapsedRealtime() + (j.getInt("expires_in") - 120) * 1000L;
        }
        return token;
    }

    private void read() {
        if (!on) return;
        try {
            fresh();
            states(new JSONArray(call("/api/states", null, token)));
            if (SystemClock.elapsedRealtime() >= pastAt) {
                pastAt = SystemClock.elapsedRealtime() + DAY_MS;
                try { past(); } catch (IOException | JSONException e) { Log.w("jarvis", "history: " + e); }
            }
            if (SystemClock.elapsedRealtime() >= dayAt) {
                dayAt = SystemClock.elapsedRealtime() + DAY_MS;
                try { day(); } catch (IOException e) { today = null; } // no calendar there: an error, not an empty list
            }
        } catch (IOException | JSONException | RuntimeException e) {
            Log.w("jarvis", "home assistant: " + e.getClass().getSimpleName() + " " + e.getMessage());
            tokenUntil = 0;
            live = false;
            trouble = e.getMessage() != null && e.getMessage().startsWith("answer 40") ? "Home Assistant refused. Run setup again." : "Can't reach Home Assistant";
        }
    }

    private void states(JSONArray all) throws JSONException {
        List<String> on = new ArrayList<>(), every = new ArrayList<>(), open = new ArrayList<>(), moving = new ArrayList<>();
        Boolean garage = null, here = null;
        boolean climate = false, air = false, gas = false, alerts = k.has("activity");
        String tune = "";
        for (int i = 0; i < all.length(); i++) {
            JSONObject e = all.getJSONObject(i), a = e.optJSONObject("attributes");
            String id = e.optString("entity_id"), s = e.optString("state");
            if (!id.isEmpty() && id.equals(k.id("motion"))) {
                if (!motion.isEmpty() && !motion.equals(s)) lookAfter = Math.min(lookAfter, SystemClock.elapsedRealtime() + SETTLE_MS);
                motion = s;
            }
            if (watched.contains(id)) {
                if (s.equals("unavailable") || s.equals("unknown")) vals.remove(id); else vals.put(id, s);
            }
            if (a == null || s.equals("unavailable") || s.equals("unknown")) continue;
            if (id.startsWith("climate.") && k.has("climate") && (k.id("climate").isEmpty() ? !climate : k.id("climate").equals(id))) {
                climate = true;
                inTemp = (float) a.optDouble("current_temperature", -99);
                inHumidity = (float) a.optDouble("current_humidity", -99);
                String act = a.optString("hvac_action");
                thermostat = s.equals("off") ? "Off" : act.isEmpty() ? s : act.substring(0, 1).toUpperCase(Locale.US) + act.substring(1);
                double lo = a.optDouble("target_temp_low"), hi = a.optDouble("target_temp_high"), one = a.optDouble("temperature");
                thermoSet = !Double.isNaN(one) ? "Set to " + Math.round(one) + "\u00b0" : Double.isNaN(lo) || Double.isNaN(hi) ? "" : "Set to " + Math.round(lo) + "\u00b0 \u2013 " + Math.round(hi) + "\u00b0";
            }
            String kind = a.optString("device_class"), name = a.optString("friendly_name", id);
            if (k.has("air") && id.startsWith("sensor.")) {
                if (kind.equals("carbon_dioxide") && !air) { air = true; co2Id = id; co2Now = (float) e.optDouble("state", -99); }
                if (kind.startsWith("volatile_organic_compounds") && !gas) { gas = true; voc = (float) e.optDouble("state", -99); vocUnit = a.optString("unit_of_measurement"); }
            }
            if (k.has("music") && id.startsWith("media_player.") && s.equals("playing") && tune.isEmpty() && (k.id("music").isEmpty() || k.id("music").equals(id))) {
                tune = a.optString("media_title");
                if (!tune.isEmpty() && !a.optString("media_artist").isEmpty()) tune += "  \u00b7  " + a.optString("media_artist");
            }
            if (id.startsWith("light.") && !a.has("entity_id") || switched.contains(id)) {
                if (!k.has("lights")) continue;
                every.add(id);
                if (s.equals("on")) on.add(id);
            } else if (id.startsWith("cover.") && kind.equals("garage") || id.startsWith("binary_sensor.") && kind.equals("garage_door")) {
                if (!k.has("garage")) continue;
                boolean is = !s.equals("closed") && !s.equals("off");
                garage = garage != null && garage || is;
            } else if (id.startsWith("person.")) {
                if (!k.has("presence") || !k.id("person").isEmpty() && !k.id("person").equals(id)) continue;
                here = here != null && here || s.equals("home");
            } else if (alerts && id.startsWith("lock.") && s.equals("unlocked")) {
                open.add(name + " unlocked");
            } else if (alerts && id.startsWith("binary_sensor.") && s.equals("on")) {
                if (kind.equals("door") || kind.equals("window") || kind.equals("opening")) open.add(name + " open");
                else if (kind.equals("smoke") || kind.equals("gas") || kind.equals("carbon_monoxide") || kind.equals("moisture")) open.add(0, name + " alert");
                else if (kind.equals("motion")) moving.add("Motion: " + name);
            }
        }
        Collections.sort(every);
        long bits = 0;
        for (String id : on) bits |= 1L << every.indexOf(id) % 60;
        lights = on.size();
        lit = bits;
        garageOpen = garage;
        song = tune;
        trouble = null;
        if (here != null && !here.equals(home)) Log.i("jarvis", "home assistant: " + (here ? "somebody is home" : "out"));
        home = here;
        open.addAll(moving);
        notes = open;
        ui.post(() -> { place(); maybeLook(); });
        if (!live) Log.i("jarvis", "home assistant: " + every.size() + " lights, garage " + garage + ", " + open.size() + " notes");
        live = true;
    }

    private void day() throws IOException, JSONException {
        if (!k.has("calendar")) return;
        JSONArray c = new JSONArray(call("/api/calendars", null, token));
        Log.i("jarvis", "home assistant: " + c.length() + " calendars");
        if (c.length() == 0) { today = null; return; }
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US), clock = new SimpleDateFormat("h:mm a", Locale.US);
        Calendar end = Calendar.getInstance();
        end.set(Calendar.HOUR_OF_DAY, 23); end.set(Calendar.MINUTE, 59); end.set(Calendar.SECOND, 59);
        String span = "?start=" + Uri.encode(iso.format(new Date())) + "&end=" + Uri.encode(iso.format(end.getTime()));
        List<String[]> out = new ArrayList<>();
        for (int i = 0; i < c.length(); i++) {
            JSONArray e = new JSONArray(call("/api/calendars/" + Uri.encode(c.getJSONObject(i).getString("entity_id")) + span, null, token));
            for (int k = 0; k < e.length(); k++) {
                String at = e.getJSONObject(k).getJSONObject("start").optString("dateTime"), title = e.getJSONObject(k).optString("summary");
                try {
                    Date d = at.isEmpty() ? null : iso.parse(at);
                    out.add(new String[] {d == null ? "All day" : clock.format(d), title, d == null ? "" : String.format(Locale.US, "%015d", d.getTime())});
                } catch (java.text.ParseException x) { Log.w("jarvis", "odd calendar time"); }
            }
        }
        Collections.sort(out, (a, b) -> a[2].compareTo(b[2]));
        today = out;
    }

    /** Posts the form if there is one, else gets. */
    private String call(String path, String form, String key) throws IOException {
        URL to = new URL(k.home + path);
        // Unencrypted only inside the house.
        if (to.getProtocol().equals("http")) {
            InetAddress a = InetAddress.getByName(to.getHost());
            if (!a.isSiteLocalAddress() && !a.isLinkLocalAddress() && !a.isLoopbackAddress()) throw new IOException("http outside the house");
        }
        HttpURLConnection h = (HttpURLConnection) to.openConnection();
        try {
            h.setConnectTimeout(5000);
            h.setReadTimeout(8000);
            h.setInstanceFollowRedirects(false);
            if (key != null) h.setRequestProperty("Authorization", "Bearer " + key);
            if (form != null) {
                h.setDoOutput(true);
                h.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                h.getOutputStream().write(form.getBytes("UTF-8"));
            }
            if (h.getResponseCode() != 200) throw new IOException("answer " + h.getResponseCode());
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            try (InputStream in = h.getInputStream()) {
                for (int n; (n = in.read(b)) > 0; ) {
                    o.write(b, 0, n);
                    if (o.size() > 4 << 20) throw new IOException("too long");
                }
            }
            return o.toString("UTF-8");
        } finally {
            h.disconnect();
        }
    }

    // ---- linking ----

    private void link() {
        if (door != null || k.home == null) return;
        byte[] r = new byte[16];
        new SecureRandom().nextBytes(r);
        StringBuilder state = new StringBuilder();
        for (byte b : r) state.append(String.format("%02x", b));
        long until = SystemClock.elapsedRealtime() + OPEN_MS;
        try (ServerSocket s = new ServerSocket(PORT)) {
            door = s;
            Log.i("jarvis", "link open");
            for (long left; (left = until - SystemClock.elapsedRealtime()) > 0; ) {
                s.setSoTimeout((int) left);
                try (Socket k = s.accept()) {
                    k.setSoTimeout(4000);
                    if (answer(k, state.toString())) return;
                } catch (java.net.SocketTimeoutException e) {
                    // a silent caller, or the time is up
                } catch (IOException | JSONException e) {
                    Log.w("jarvis", "link: " + e.getMessage());
                }
            }
        } catch (IOException e) {
            Log.w("jarvis", "link: " + e.getMessage());
        } finally {
            door = null;
            Log.i("jarvis", "link closed");
        }
    }

    /** True once linked. */
    private boolean answer(Socket k, String state) throws IOException, JSONException {
        InetAddress who = k.getInetAddress();
        if (!who.isSiteLocalAddress()) return false;
        byte[] b = new byte[4096];
        int n = 0;
        InputStream in = k.getInputStream();
        while (n < b.length) {
            int m = in.read(b, n, b.length - n);
            if (m < 0) break;
            n += m;
            if (new String(b, 0, n, "ISO-8859-1").contains("\r\n")) break;
        }
        String[] line = new String(b, 0, n, "ISO-8859-1").split("\r\n")[0].split(" ");
        if (line.length < 2 || !line[0].equals("GET")) return false;
        String me = "http://" + k.getLocalAddress().getHostAddress() + ":" + PORT;
        Uri u = Uri.parse(me + line[1]);
        if ("/".equals(u.getPath())) {
            say(k, "302 Found", "Location: " + this.k.home + "/auth/authorize?response_type=code&client_id=" + Uri.encode(me + "/")
                    + "&redirect_uri=" + Uri.encode(me + "/done") + "&state=" + state + "\r\n", "");
            return false;
        }
        if (!"/done".equals(u.getPath())) { say(k, "404 Not Found", "", ""); return false; }
        String code = u.getQueryParameter("code");
        if (code == null || !state.equals(u.getQueryParameter("state"))) { say(k, "400 Bad Request", "", "That link has expired. Ask for a new one."); return false; }
        JSONObject j;
        try {
            j = new JSONObject(call("/auth/token", "grant_type=authorization_code&code=" + Uri.encode(code) + "&client_id=" + Uri.encode(me + "/"), null));
        } catch (IOException e) {
            say(k, "502 Bad Gateway", "", "Home Assistant did not accept that. Please try again.");
            throw e;
        }
        keep.edit().putString("refresh", j.getString("refresh_token")).putString("client", me + "/").commit();
        say(k, "200 OK", "", "Linked. Jarvis on the TV can now see your home.");
        Log.i("jarvis", "linked");
        ui.post(() -> { demo = false; if (on) start(); });
        return true;
    }

    private static void say(Socket k, String status, String more, String text) throws IOException {
        String page = text.isEmpty() ? "" : "<!doctype html><meta name=viewport content='width=device-width'><body style='background:#04121c;color:#d6f8ff;font:22px -apple-system,sans-serif;padding:15vh 8vw'>" + text;
        k.getOutputStream().write(("HTTP/1.1 " + status + "\r\n" + more + "Content-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nContent-Length: "
                + page.getBytes("UTF-8").length + "\r\nConnection: close\r\n\r\n" + page).getBytes("UTF-8"));
        k.getOutputStream().flush();
    }
}
