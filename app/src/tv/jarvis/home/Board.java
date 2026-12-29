package tv.jarvis.home;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Picture;
import android.graphics.RenderNode;
import android.os.Build;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** The numbers around the house while the TV rests. Drawn anew once a second into a node, which every frame shows again. */
final class Board {
    private static final int CY = 0x35D6FF, IC = 0xD6F8FF, AM = 0xFFB347, RED = 0xFF6A55, GR = 0x5CF0B0;
    private static final Typeface THIN = Typeface.create("sans-serif-thin", Typeface.NORMAL);
    private static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private static final Typeface MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final float L = 80, LR = 540, R = 1410, RR = 1840;

    private final Stats st;
    private final Hub hub;
    private final TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Config k;
    private final Object node = Build.VERSION.SDK_INT >= 29 ? Layer.make() : null;
    /** Before Android 10 there is no RenderNode for apps. */
    private Picture old;

    /** Apart, so that older Androids never load it. */
    private static final class Layer {
        static Object make() { RenderNode n = new RenderNode("board"); n.setPosition(0, 0, 1920, 1080); return n; }
        static boolean empty(Object n) { return !((RenderNode) n).hasDisplayList(); }
        static Canvas begin(Object n) { return ((RenderNode) n).beginRecording(); }
        static void end(Object n) { ((RenderNode) n).endRecording(); }
        static void draw(Object n, Canvas to, float dx, float dy, float a) {
            RenderNode r = (RenderNode) n;
            r.setTranslationX(dx); r.setTranslationY(dy); r.setAlpha(a);
            to.drawRenderNode(r);
        }
    }
    private final Path path = new Path();
    private long drawnAt = -9999;
    private Canvas g;

    Board(Stats st, Hub hub, Config k) {
        this.st = st; this.hub = hub; this.k = k;
    }

    void draw(Canvas to, String clock, float a) {
        long ms = SystemClock.uptimeMillis();
        if (ms - drawnAt >= 1000 || (node == null ? old == null : Layer.empty(node))) {
            drawnAt = ms;
            Picture p = node == null ? new Picture() : null;
            g = p != null ? p.beginRecording(1920, 1080) : Layer.begin(node);
            try { paint(clock); } catch (RuntimeException e) { android.util.Log.w("jarvis", "board", e); }
            finally { if (p != null) { p.endRecording(); old = p; } else Layer.end(node); }
        }
        // A slow drift of a few pixels, so that nothing stands on the same spot for days.
        double m = ms / 60_000.0;
        float dx = (float) (6 * Math.sin(m / 7)), dy = (float) (5 * Math.sin(m / 11));
        if (node != null) { Layer.draw(node, to, dx, dy, a); return; }
        int layer = a < .99f ? to.saveLayerAlpha(0, 0, 1920, 1080, Math.round(255 * a)) : to.save();
        to.translate(dx, dy);
        to.drawPicture(old);
        to.restoreToCount(layer);
    }

    // ---- small parts ----

    private void put(String s, float x, float y, float size, Typeface f, int col) {
        p.setTypeface(f); p.setTextSize(size); p.setLetterSpacing(0); p.setTextAlign(Paint.Align.LEFT);
        p.setColor(0xFF000000 | col);
        g.drawText(s, x, y, p);
    }

    private void right(String s, float x, float y, float size, Typeface f, int col) {
        p.setTypeface(f); p.setTextSize(size); p.setLetterSpacing(0); p.setTextAlign(Paint.Align.RIGHT);
        p.setColor(0xFF000000 | col);
        g.drawText(s, x, y, p);
    }

    private void mid(String s, float x, float y, float size, Typeface f, int col) {
        p.setTypeface(f); p.setTextSize(size); p.setLetterSpacing(0); p.setTextAlign(Paint.Align.CENTER);
        p.setColor(0xFF000000 | col);
        g.drawText(s, x, y, p);
    }

    private void head(String s, float x, float x1, float y) {
        p.setTypeface(MED); p.setTextSize(20); p.setLetterSpacing(.18f); p.setTextAlign(Paint.Align.LEFT);
        p.setColor(0xFF000000 | CY);
        g.drawText(s, x, y, p);
        q.setStyle(Paint.Style.FILL); q.setColor(0x5035D6FF);
        g.drawRect(x, y + 10, x1, y + 12, q);
        q.setColor(0xFF35D6FF);
        g.drawRect(x, y + 9, x + 44, y + 13, q);
    }

    private void row(String name, String value, int col, float x, float x1, float y) {
        put(name, x, y, 22, LIGHT, CY);
        p.setTypeface(MED); p.setTextSize(22);
        right(TextUtils.ellipsize(value, p, x1 - x - 14 - p.measureText(name), TextUtils.TruncateAt.END).toString(), x1, y, 22, MED, col);
    }

    private void bar(float x, float x1, float y, float v, int col) {
        q.setStyle(Paint.Style.FILL);
        q.setColor(0x3335D6FF); g.drawRect(x, y, x1, y + 6, q);
        q.setColor(0xFF000000 | col); g.drawRect(x, y, x + (x1 - x) * Math.max(0, Math.min(1, v)), y + 6, q);
    }

    /** A line through the values, filled below, from x to x1 and y (top) to y1. */
    private void chart(float[] v, float x, float x1, float y, float y1, float lo, float hi, int col) {
        if (v == null || v.length < 2) return;
        path.rewind();
        for (int i = 0; i < v.length; i++) {
            float px = x + (x1 - x) * i / (v.length - 1), py = y1 - (y1 - y) * (v[i] - lo) / Math.max(.01f, hi - lo);
            if (i == 0) path.moveTo(px, py); else path.lineTo(px, py);
        }
        q.setStyle(Paint.Style.STROKE); q.setStrokeWidth(2.5f); q.setColor(0xFF000000 | col);
        g.drawPath(path, q);
        path.lineTo(x1, y1); path.lineTo(x, y1); path.close();
        q.setStyle(Paint.Style.FILL); q.setColor(0x28000000 | col);
        g.drawPath(path, q);
    }

    private static float min(float[] v) { float m = v[0]; for (float f : v) m = Math.min(m, f); return m; }
    private static float max(float[] v) { float m = v[0]; for (float f : v) m = Math.max(m, f); return m; }
    private static String time(long at, String f) { return new SimpleDateFormat(f, Locale.US).format(new Date(at)); }

    // ---- the panels ----

    private void paint(String clock) {
        long now = System.currentTimeMillis();
        put(clock, L - 6, 176, 104, THIN, IC);
        put(time(now, "EEEE, MMMM d"), L, 222, 28, LIGHT, CY);
        if (k.has("weather")) { weather(now); week(); }
        network(inside(now));
        song();
    }

    private void weather(long now) {
        Stats.Sky s = st.now;
        String warn = st.warning, soon = warn != null ? warn : st.rain;
        head("OUTSIDE", L, LR, 292);
        if (s == null || st.temp == null) { put("Waiting for the weather", L, 340, 24, LIGHT, IC); return; }
        put(st.temp, L, 378, 72, LIGHT, IC);
        put(st.sky, L + 150, 342, 22, MED, AM);
        put("Feels like " + s.feels + "\u00b0", L + 150, 374, 22, LIGHT, IC);
        right(st.range, LR, 374, 20, MED, CY);
        float c1 = L + 215, c2 = L + 245;
        row("Wind", s.wind, IC, L, c1, 424);
        row("Gusts", s.gust, IC, c2, LR, 424);
        row("Humidity", s.humidity + "%", IC, L, c1, 460);
        row("UV today", s.uv, IC, c2, LR, 460);
        row("Rain", s.wet + "%", s.wet >= 45 ? AM : IC, L, c1, 496);
        int aqi = st.aqi;
        row("Air", aqi < 0 ? "\u2013" : aqi + (aqi <= 50 ? " good" : aqi <= 100 ? " fair" : " poor"), aqi > 100 ? RED : aqi > 50 ? AM : GR, c2, LR, 496);

        head("NEXT 24 HOURS", L, LR, 556);
        if (s.temps.length > 1) {
            float lo = min(s.temps), hi = max(s.temps), w = (LR - L) / (s.temps.length - 1);
            q.setStyle(Paint.Style.FILL); q.setColor(0x603C8CFF);
            for (int i = 0; i < s.rain.length; i++) g.drawRect(L + w * i - 6, 690 - .9f * s.rain[i], Math.min(LR, L + w * i + 6), 690, q);
            chart(s.temps, L, LR, 604, 676, lo, hi, AM);
            put("High " + Math.round(hi) + "\u00b0  \u00b7  Low " + Math.round(lo) + "\u00b0", L, 594, 18, MED, IC);
            right("bars: chance of rain", LR, 594, 16, LIGHT, CY);
            for (int i = 0; i < s.temps.length; i += 6) {
                float x = L + w * i;
                String h = i == 0 ? "Now" : time(s.from + i * 3600_000L, "h a");
                if (i == 0) put(h, x, 714, 17, MED, CY); else if (i + 6 > s.temps.length) right(h, LR, 714, 17, MED, CY); else mid(h, x, 714, 17, MED, CY);
            }
        }
        if (k.has("sky")) {
        head("SUN AND MOON", L, LR, 770);
        boolean up = now >= s.rise && now < s.set;
        float d = Math.max(0, Math.min(1, (now - s.rise) / (float) Math.max(1, s.set - s.rise)));
        q.setStyle(Paint.Style.STROKE); q.setStrokeWidth(2); q.setColor(0x7035D6FF);
        g.drawArc(L + 30, 792, L + 230, 932, 180, 180, false, q);
        q.setStyle(Paint.Style.FILL); q.setColor(up ? 0xFFFFB347 : 0x60FFB347);
        g.drawCircle(L + 130 - 100 * (float) Math.cos(Math.PI * d), 862 - 70 * (float) Math.sin(Math.PI * d), 10, q);
        put(time(s.rise, "h:mm a"), L, 890, 18, MED, IC);
        put(time(s.set, "h:mm a"), L + 185, 890, 18, MED, IC);
        long left = up ? s.set - now : (now < s.rise ? s.rise : s.rise2) - now;
        put(up ? "Daylight left" : "Sunrise in", L + 290, 818, 18, LIGHT, CY);
        put(left / 3600_000 + " h " + left / 60_000 % 60 + " m", L + 290, 846, 24, MED, IC);
        put(Orbit.phaseName(now) + " " + Orbit.lit(now) + "%", L + 290, 884, 18, MED, IC);
        }
        if (soon != null) {
            int col = warn != null ? RED : CY;
            q.setColor(0xFF000000 | col); g.drawRect(L, 932, L + 5, 962, q);
            p.setTypeface(MED); p.setTextSize(24);
            put(TextUtils.ellipsize(soon, p, LR - L - 20, TextUtils.TruncateAt.END).toString(), L + 18, 956, 24, MED, col);
        }
    }

    /** Draws what Home Assistant knows, and returns the height at which the next panel starts. */
    private float inside(long now) {
        float y = 124;
        if (k.home == null && !k.demo) return y;
        if (!hub.live) {
            head("HOME ASSISTANT", R, RR, y);
            String at = hub.linked() ? null : hub.address();
            if (at != null) {
                put("To link it, open this address on", R, y + 48, 24, LIGHT, IC);
                put("your phone and sign in:", R, y + 80, 24, LIGHT, IC);
                put(at, R, y + 124, 28, MED, AM);
                return y + 190;
            }
            put(hub.trouble != null ? hub.trouble : hub.linked() ? "Waiting for Home Assistant" : "Not linked. Run setup again.", R, y + 48, 22, LIGHT, IC);
            return y + 114;
        }
        float hum = hub.inHumidity, co2 = hub.co2Now, voc = hub.voc;
        boolean climate = k.has("climate") && hub.inTemp > -90, air = k.has("air") && (co2 >= 0 || voc >= 0);
        if (climate || air) head("INSIDE", R, RR, y);
        if (climate) {
            put(Math.round(hub.inTemp) + "\u00b0", R, y + 82, 72, LIGHT, IC);
            put(hub.thermostat, R + 130, y + 48, 21, MED, AM);
            put(hub.thermoSet, R + 130, y + 78, 21, LIGHT, IC);
            y += 82;
            if (hum >= 0) {
                row("Humidity", Math.round(hum) + "%", hum > 60 || hum < 30 ? AM : IC, R, RR, y + 44);
                bar(R, RR, y + 56, hum / 100, CY);
                y += 56;
            }
        }
        if (air && co2 >= 0) {
            int col = co2 > 1400 ? RED : co2 > 1000 ? AM : GR;
            row("CO\u2082", Math.round(co2) + " ppm" + (co2 > 1400 ? "  stuffy" : co2 > 1000 ? "  high" : "  fresh"), col, R, RR, y + 40);
            y += 40;
            float[] h = hub.co2;
            if (h != null) {
                float lo = Math.min(400, min(h)), hi = Math.max(1100, max(h));
                chart(h, R, RR, y + 14, y + 70, lo, hi, col);
                put("CO\u2082, last 24 hours", R, y + 90, 15, LIGHT, CY);
                right("peak " + Math.round(max(h)), RR, y + 90, 15, MED, IC);
                y += 90;
            }
        }
        if (air && voc >= 0) { row("Chemicals in the air", Math.round(voc) + " " + hub.vocUnit, IC, R, RR, y + 36); y += 36; }
        if (climate || air) y += 60;

        Boolean garage = hub.garageOpen, home = hub.home;
        List<String> notes = hub.notes;
        List<String[]> day = hub.today, acts = hub.activity();
        float top = y;
        y += 2;
        if (garage != null) row("Garage door", garage ? "Open" : "Closed", garage ? AM : GR, R, RR, y += 40);
        if (home != null) row(k.name.isEmpty() ? "Anyone" : k.name, home ? "Home" : "Away", IC, R, RR, y += 40);
        for (String[] a : acts) row(a[0], ago(hub.val(a[1]), now), IC, R, RR, y += 40);
        if (!notes.isEmpty()) row("Now", notes.get(0), AM, R, RR, y += 40);
        else if (day != null && !day.isEmpty()) row(day.get(0)[0], day.get(0)[1], IC, R, RR, y += 40);
        if (y == top + 2) return top;
        head("HOUSE", R, RR, top);
        return y + 68;
    }

    private void network(float y) {
        if (!k.has("network")) return;
        head("NETWORK", R, RR, y);
        if (k.has("speed")) {
            row("Download", st.speed == null ? "checking" : st.speed, IC, R, RR, y + 42);
            chart(st.curve, R, RR, y + 54, y + 88, 0, 1, CY);
            y += 80;
        }
        row("Response time", st.ping < 0 ? "\u2013" : st.ping + " ms", st.ping > 100 ? AM : IC, R, RR, y + 42);
        row("Wi-Fi", st.wifi, IC, R, RR, y + 76);
        row("TV memory free", st.memory.replace(" free", ""), IC, R, RR, y + 110);
    }

    private static String ago(String iso, long now) {
        if (iso == null || iso.length() < 19) return "\u2013";
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US);
            long at = f.parse(iso.replaceFirst("\\.\\d+", "")).getTime(), m = (now - at) / 60_000;
            return m < 1 ? "just now" : m < 60 ? m + " min ago" : m < 1440 ? time(at, "h:mm a") : m / 1440 + (m < 2880 ? " day ago" : " days ago");
        } catch (java.text.ParseException e) { return "\u2013"; }
    }

    private void week() {
        Stats.Sky s = st.now;
        float x = 610, x1 = 1350;
        if (s != null && s.days.length > 0) {
            float w = (x1 - x) / s.days.length, lo = min(s.lows), hi = max(s.highs);
            q.setStyle(Paint.Style.FILL); q.setColor(0xB0020D18); g.drawRect(x - 10, 874, x1 + 10, 1024, q);
            for (int i = 0; i < s.days.length; i++) {
                float c = x + w * (i + .5f);
                mid(i == 0 ? "Today" : s.days[i], c, 902, 20, MED, i == 0 ? AM : CY);
                mid(s.skies[i], c, 928, 16, LIGHT, IC);
                float a = 938 + 46 * (hi - s.highs[i]) / Math.max(1, hi - lo), b = 942 + 46 * (hi - s.lows[i]) / Math.max(1, hi - lo);
                q.setColor(0xFFFFB347); g.drawRoundRect(c - 3, a, c + 3, b, 3, 3, q);
                right(Math.round(s.highs[i]) + "\u00b0", c - 10, 972, 20, MED, IC);
                put(Math.round(s.lows[i]) + "\u00b0", c + 10, 972, 20, LIGHT, CY);
                mid(s.wets[i] + "% rain", c, 1010, 16, LIGHT, s.wets[i] >= 45 ? AM : CY);
            }
        }
    }

    private void song() {
        if (hub.song.isEmpty()) return;
        p.setTypeface(MED); p.setTextSize(20);
        put(TextUtils.ellipsize("\u266a  " + hub.song, p, LR - L, TextUtils.TruncateAt.END).toString(), L, 1000, 20, MED, AM);
    }
}
