package tv.jarvis.home;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * What the owner chose in setup.html, kept as JSON on the TV only. {@link Setup} stores it and ends the app's
 * process, so it is read once per process. Nothing chosen: everything that needs an answer is off.
 */
final class Config {
    static final String FILE = "config";
    private static volatile Config one;
    final JSONObject j;
    final boolean demo;
    final String name, home;
    final boolean us, metric;
    final double lat, lon, facing;
    final boolean place;
    final int on, off;

    private Config(JSONObject j) {
        this.j = j;
        demo = j.optBoolean("demo");
        name = demo ? "Alex" : j.optString("name").trim();
        String h = j.optString("ha").trim();
        while (h.endsWith("/")) h = h.substring(0, h.length() - 1);
        home = h.matches("https?://[A-Za-z0-9.\\-\\[\\]:]+") && !demo ? h : null;
        metric = j.optBoolean("metric");
        lat = demo ? 40 : j.optDouble("lat", Double.NaN);
        lon = demo ? -100 : j.optDouble("lon", Double.NaN);
        place = Math.abs(lat) <= 90 && Math.abs(lon) <= 180;
        us = j.optBoolean("us");
        facing = j.optDouble("facing", 180);
        on = hour(j.optInt("on", 7), 7);
        off = hour(j.optInt("off", 23), 23);
    }

    private static int hour(int h, int or) { return h >= 0 && h < 24 ? h : or; }

    static Config get(Context c) {
        if (one == null) {
            JSONObject j;
            try { j = new JSONObject(c.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("json", "{}")); }
            catch (JSONException e) { j = new JSONObject(); }
            one = new Config(j);
        }
        return one;
    }

    /** Whether a feature is on. Those that need Home Assistant or a place are off without it. */
    boolean has(String feature) {
        JSONObject f = j.optJSONObject("f");
        if (demo) return !feature.equals("greeting") && !feature.equals("soundbar") && !feature.equals("hours") && !feature.equals("driveway");
        if (f == null || !f.optBoolean(feature)) return false;
        switch (feature) {
            case "weather": case "warnings": case "sky": return place;
            case "climate": case "air": case "lights": case "garage": case "presence": case "activity": case "calendar": case "music": return home != null;
            case "driveway": return home != null && !id("camera").isEmpty() && !id("ai").isEmpty();
            default: return true;
        }
    }

    /** An entity of Home Assistant's, or "". */
    String id(String what) {
        String s = j.optString(what).trim();
        return s.matches("[a-z_]+\\.[a-z0-9_]+") ? s : "";
    }

    JSONArray list(String what) {
        JSONArray a = j.optJSONArray(what);
        return a == null ? new JSONArray() : a;
    }

    /** One of the owner's cars. */
    static final class Car {
        /** 0 the SUV's model, 1 the hatchback's. */
        int model;
        String name, year, look;
        /** garage, left, right (as seen from the street) or street. */
        String at;
        /** Gone while the owner is out. */
        boolean follows;
    }

    Car[] cars() {
        JSONArray a = demo ? sample() : list("cars");
        Car[] o = new Car[Math.min(3, a.length())];
        for (int i = 0; i < o.length; i++) {
            JSONObject k = a.optJSONObject(i);
            if (k == null) k = new JSONObject();
            Car c = o[i] = new Car();
            c.model = "hatch".equals(k.optString("model")) ? 1 : 0;
            c.name = cut(k.optString("name", "Car"), 16).toUpperCase(java.util.Locale.US);
            c.year = cut(k.optString("year"), 6);
            c.look = cut(k.optString("look"), 80);
            c.at = k.optString("at", "garage");
            c.follows = k.optBoolean("follows");
        }
        return o;
    }

    private static String cut(String s, int n) { return s.length() > n ? s.substring(0, n) : s; }

    private static JSONArray sample() {
        try {
            return new JSONArray("[{\"model\":\"suv\",\"name\":\"Family SUV\",\"year\":\"2024\",\"at\":\"garage\"},{\"model\":\"hatch\",\"name\":\"Hatchback\",\"year\":\"2021\",\"at\":\"left\"}]");
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }
}
