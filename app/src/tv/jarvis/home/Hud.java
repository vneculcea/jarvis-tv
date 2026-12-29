package tv.jarvis.home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.Choreographer;
import android.view.KeyEvent;
import android.view.View;

import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The whole screen, in 1920x1080 units. The flat look is the default, so {@link #DEEP} is off; on, the
 * scene is seen in perspective by a camera {@link #E} units away. Tiles are painted once off the
 * UI thread, both at rest and selected; a frame only places those pictures. The reactor and the idle house are drawn live. Runs at half the display rate while
 * nothing but the slow movement is going on, and not at all when the screen is not in front.
 */
final class Hud extends View implements Choreographer.FrameCallback {
    interface Opener { void open(Entry e); }

    /** A picture and where its corner goes. */
    private static final class Pic {
        final Bitmap b;
        final float x, y;
        Pic(Bitmap b, float x, float y) { this.b = still(b); this.x = x; this.y = y; }
    }

    /** The tiles and the pictures made for them. */
    static final class Scene {
        List<Entry> apps, chips;
        Pic[] tile, tileUp, chip, chipUp, head;
        Bitmap bg, glow, core;
        final Bitmap[] ring = new Bitmap[RINGS.length], edge = new Bitmap[RINGS.length];
    }

    private static final boolean DEEP = false;
    private static final int CY = 0x35D6FF, IC = 0xD6F8FF, AM = 0xFFB347, BG = 0xFF01060D;
    private static final int COLS = 4, ROWS = 3, PAGE = COLS * ROWS;
    private static final float E = 1700, GX = 790, GY = 232, DX = 252, DY = 200, TW = 226, TH = 170;
    private static final float CHY = 856, CHW = 182, CHH = 70, CHD = 200, LIFT = DEEP ? 125 : 0, CHLIFT = DEEP ? 70 : 0;
    private static final float RX = 385, RY = 505, R = 205, TAU = (float) (Math.PI * 2);
    /** radius, segments, gap, width, opacity, speed, height above the base. */
    private static final float[][] RINGS = {
        {.98f, 3, .18f, 3, .9f, .35f, -70}, {.88f, 6, .5f, 10, .6f, -.48f, -20},
        {.78f, 2, .3f, 3, .9f, .92f, 95}, {.70f, 24, .45f, 9, .65f, -.22f, 45}};
    private static final int[] RING_ORDER = {0, 1, 3, 2};
    /** Untouched for so long, the screen turns to the stats. */
    private final long idleMs;
    private static final Typeface THIN = Typeface.create("sans-serif-thin", Typeface.NORMAL);
    private static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private static final Typeface MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    private final Opener opener;
    private final Stats stats;
    private final House house;
    private final Config k;
    private final Config.Car[] mine;
    private final boolean showHouse, showSky, hours;
    private final Hub hub;
    private final Board board;
    /** Lies over this view; shown only with the house. */
    final Cars cars;
    private final Paint pic = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint tint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix mx = new Matrix();
    private final float[] mv = new float[9], seg = new float[4 * 72], seg2 = new float[4 * 72];
    private final RectF box = new RectF();
    private final float[][] dust = new float[34][4];
    private final Date now = new Date();
    private final Calendar cal = Calendar.getInstance();
    private Scene s;
    /** Selected app, and chip or -1 while the apps have the selection. */
    private int app, chip = -1;
    private float[] lift = new float[0], chipLift = new float[0];
    /** The power-up plays when the TV wakes and when the app first starts, not on every Home press. */
    private static boolean shown;
    private boolean running, idleOn, held;
    private float t = 20, ang, kick, idle, bootAt = -99, launchAt = -99, typedAt = 0, swayX, swayY;
    private long lastMs, lastKey, frames, offAt = -60_000;

    Hud(Context c, Opener opener, Stats stats) {
        super(c);
        this.opener = opener;
        this.stats = stats;
        house = House.get(c);
        hub = Hub.get(c);
        k = Config.get(c);
        mine = k.cars();
        idleMs = Math.max(5, Math.min(3600, k.j.optInt("idle", 120))) * 1000L;
        showHouse = k.has("house"); showSky = k.has("sky"); hours = k.has("hours");
        board = new Board(stats, hub, k);
        cars = new Cars(c, house);
        setFocusable(true);
        setDefaultFocusHighlightEnabled(false);
        line.setStyle(Paint.Style.STROKE);
        java.util.Random r = new java.util.Random(5);
        for (float[] d : dust) {
            d[0] = r.nextFloat() * 2100 - 90;
            d[1] = r.nextFloat() * 1080;
            d[2] = DEEP ? r.nextFloat() * 900 - 500 : 0;
            d[3] = r.nextFloat() * TAU;
        }
    }

    void show(Scene next) {
        String id = s != null && app < s.apps.size() ? s.apps.get(app).id : null;
        app = Math.max(0, Math.min(app, next.apps.size() - 1));
        for (int i = 0; id != null && i < next.apps.size(); i++) if (next.apps.get(i).id.equals(id)) app = i;
        chip = Math.min(chip, next.chips.size() - 1);
        if (!shown) powerUp();
        shown = true;
        s = next;
        lift = new float[next.apps.size()];
        chipLift = new float[next.chips.size()];
        describe();
        invalidate();
    }

    // ---- running ----

    void start(boolean woke) {
        lastKey = SystemClock.uptimeMillis();
        launchAt = -99;
        idleOn = false;
        idle = 0;
        kick = 1;
        if (woke) powerUp();
        if (running) return;
        running = true;
        lastMs = lastKey;
        Choreographer.getInstance().postFrameCallback(this);
    }

    void stop() {
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
    }

    /** The reactor lights and the tiles fly in. */
    void powerUp() {
        if (t - bootAt < 6) return;
        bootAt = t;
        typedAt = t + 1.6f;
        idleOn = false;
        idle = 0;
        lastKey = SystemClock.uptimeMillis();
    }

    /** For checks from adb: show the house now. */
    void idleNow() { t = Math.round(t / 24.17f) * 24.17f; lastKey = SystemClock.uptimeMillis() - idleMs; }

    @Override
    public void doFrame(long ns) {
        if (!running) return;
        Choreographer.getInstance().postFrameCallback(this);
        boolean busy = t - bootAt < 4 || t - launchAt < 2.6f || kick > .06f || idle > .01f && idle < .99f;
        if (!busy && (frames++ & 1) == 1) return;
        long ms = SystemClock.uptimeMillis();
        step(Math.min(.05f, (ms - lastMs) / 1000f), ms);
        lastMs = ms;
        invalidate();
    }

    private void step(float dt, long ms) {
        t += dt;
        long quiet = ms - lastKey;
        idleOn = quiet >= idleMs;
        boolean late = quiet > Hours.NIGHT_IDLE_MS && Hours.night(getContext()), hold = hours && !late;
        if (late && ms - offAt > 60_000) { offAt = ms; Guard.off(); }
        if (held != hold) {
            held = hold;
            android.view.Window w = ((android.app.Activity) getContext()).getWindow();
            if (held) w.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        idle += ((idleOn ? 1 : 0) - idle) * Math.min(1, dt * 3);
        if (!idleOn && idle < .01f) idle = 0;
        kick -= kick * Math.min(1, dt * 2.2f);
        float b = t - bootAt, l = t - launchAt;
        ang += dt * (b < 1.6f ? 6 * (1.6f - b) + 1 : l < 1.4f ? 1 + 5 * (float) Math.sin(l / 1.4f * Math.PI) : 1 + kick * 3);
        float f = Math.min(1, dt * 10);
        for (int i = 0; i < lift.length; i++) lift[i] += ((chip < 0 && i == app ? 1 : 0) - lift[i]) * f;
        for (int i = 0; i < chipLift.length; i++) chipLift[i] += ((i == chip ? 1 : 0) - chipLift[i]) * f;
        house.park = hub.park;
        house.aim(980, 640, 8.6f, t * .26f);
        if (hub.live) house.light(hub.lit); else house.lit = 0;
        float up = Boolean.TRUE.equals(hub.garageOpen) ? 1 : 0; // shut, but clear, unless known to be open
        house.open += Math.max(-dt / 4, Math.min(dt / 4, up - house.open));
        house.view()[9] = House.beam(t);
        cars.frame(house.view(), hub.park, showHouse && idle > .02f ? ease(idle * 1.4f - .3f) : 0);
        if (!DEEP) return;
        swayX = (float) Math.sin(t * .55f);
        swayY = (float) Math.sin(t * .37f + 1);
    }

    // ---- keys ----

    @Override
    public boolean onKeyDown(int key, KeyEvent e) {
        if (s == null || s.apps.isEmpty()) return super.onKeyDown(key, e);
        lastKey = SystemClock.uptimeMillis();
        boolean mine = key >= KeyEvent.KEYCODE_DPAD_UP && key <= KeyEvent.KEYCODE_DPAD_CENTER
                || key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_MENU;
        // The first press only brings the tiles back.
        if (mine && (idleOn || idle > .5f)) { kick = 1; return true; }
        if (mine && t - launchAt < 1) return true;
        int n = s.apps.size();
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (chip >= 0) move(app, Math.max(0, chip - 1));
                else if (app % COLS > 0) move(app - 1, -1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (chip >= 0) move(app, Math.min(s.chips.size() - 1, chip + 1));
                else if (app % COLS < COLS - 1 && app < n - 1) move(app + 1, -1);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (chip >= 0) move(app, -1);
                else if (app >= COLS) move(app - COLS, -1);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (chip >= 0) return true;
                if (app / COLS < (n - 1) / COLS) move(Math.min(n - 1, app + COLS), -1);
                else move(app, Math.min(s.chips.size() - 1, app % COLS));
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (e.getRepeatCount() == 0) launch(current());
                return true;
            case KeyEvent.KEYCODE_MENU:
                move(app, s.chips.size() - 1);
                return true;
            default:
                return super.onKeyDown(key, e);
        }
    }

    /** Opens it as the logo reaches the reactor; the shockwave covers the app's loading. */
    private void launch(Entry e) {
        launchAt = t;
        postDelayed(() -> opener.open(e), 480);
    }

    private Entry current() { return chip >= 0 ? s.chips.get(chip) : s.apps.get(app); }

    private void move(int toApp, int toChip) {
        if (toApp == app && toChip == chip) return;
        app = toApp;
        chip = toChip;
        kick = 1;
        describe();
    }

    /** For the screen reader. */
    private void describe() {
        if (!s.apps.isEmpty()) setContentDescription(current().label);
    }

    // ---- drawing a frame ----

    private static float clamp(float v) { return Math.max(0, Math.min(1, v)); }
    private static float ease(float v) { v = 1 - clamp(v); return 1 - v * v * v; }
    private static float depth(float x) { return DEEP ? (x - GX) * .15f - 50 : 0; }

    private void put(Canvas g, Pic p, float dx, float dy, float alpha) {
        if (alpha <= .004f) return;
        pic.setAlpha(Math.round(255 * clamp(alpha)));
        g.drawBitmap(p.b, p.x + dx, p.y + dy, pic);
    }

    private void glow(Canvas g, float x, float y, float r, float alpha) {
        pic.setAlpha(Math.round(255 * clamp(alpha)));
        box.set(x - r, y - r, x + r, y + r);
        g.drawBitmap(s.glow, null, box, pic);
    }

    @Override
    protected void onDraw(Canvas g) {
        if (s == null || s.apps.isEmpty()) { g.drawColor(BG); return; }
        float k = getWidth() / 1920f;
        g.scale(k, k);
        pic.setAlpha(255);
        g.drawBitmap(s.bg, 0, 0, pic);
        now.setTime(System.currentTimeMillis());
        cal.setTime(now);
        dust(g, false);
        float ui = 1 - ease(idle * 1.6f), b = t - bootAt, l = t - launchAt;
        if (ui > .01f) {
            int layer = ui < .99f ? g.saveLayerAlpha(0, 0, 1920, 1080, Math.round(255 * ui)) : -1;
            reactor(g, b);
            tiles(g, b);
            words(g, b);
            centre(g, b, l);
            if (layer >= 0) g.restoreToCount(layer);
        }
        if (idle > .02f) {
            float a = ease(idle * 1.4f - .3f);
            if (!showHouse) {
                int layer = g.saveLayerAlpha(0, 0, 1920, 1080, Math.round(255 * a));
                g.translate(980 - RX, 480 - RY);
                reactor(g, 9);
                g.restoreToCount(layer);
                board.draw(g, clock(), a);
                dust(g, true);
                return;
            }
            glow(g, 980, 560, 560, .42f * a);
            heavens(g, a);
            if (showSky) orbs(g, a);
            int clip = g.save();
            g.clipRect(575, 0, 1385, 1080);
            house.draw(g, t, a);
            house.scan(g, House.beam(t), a);
            g.restoreToCount(clip);
            labels(g, a);
            if (showSky && sunAt[1] <= -.8) under(g, a, sunAt, 845, AM, "Sun", sunRise, "");
            falling(g, a);
            board.draw(g, clock(), a);
        }
        dust(g, true);
    }


    /** Lines up to the name of each car, while the front is close. */
    private void labels(Canvas g, float a) {
        a *= ease((house.close - .55f) / .4f);
        if (a < .02f) return;
        placed = 0;
        for (int i = 0; i < hub.park.length; i++) {
            float[] p = hub.park[i];
            if (p[0] == 0) continue;
            String name = mine[i].name, more = mine[i].year.isEmpty() ? "" : mine[i].year + "  \u00b7  ";
            if (p[2] < 0) label(g, a, p[1], 6.6f, .4f, 60, -150 - 80 * i, name, more + "GARAGE");
            else if (p[1] > 30) label(g, a, p[1], 6, p[2], 130, -100, name, more + "STREET");
            else label(g, a, p[1], .8f, p[2] + 8.2f, p[1] < 19 ? -110 : 60, p[2] > 20 ? 40 : 90, name, more + "DRIVEWAY");
        }
    }

    /** Names already placed in this frame, so that none covers another. */
    private final float[][] tags = new float[3][2];
    private int placed;

    private void label(Canvas g, float a, float x, float y, float z, float dx, float dy, String name, String more) {
        float[] q = house.spot(x, y, z);
        float px = q[0], py = q[1], w = 220;
        float ex = Math.max(590, Math.min(1370 - w, px + dx)), ey = Math.min(790, py + dy);
        boolean up = dy < 0;
        for (int i = 0; i < placed; i++) if (Math.abs(ex - tags[i][0]) < w + 25 && Math.abs(ey - tags[i][1]) < 70) { if (!up && tags[i][1] + 78 > 790) up = true; ey = tags[i][1] + (up ? -78 : 78); i = -1; }
        tags[placed][0] = ex; tags[placed++][1] = ey;
        text.setColor(Math.round(200 * a) << 24 | 0x020D18);
        g.drawRect(ex, ey - 42, ex + w, ey + 38, text);
        text.setStrokeWidth(2);
        text.setColor(Math.round(230 * a) << 24 | AM & 0xFFFFFF);
        g.drawLine(px, py, ex, ey, text);
        g.drawLine(ex, ey, ex + w, ey, text);
        g.drawCircle(px, py, 5, text);
        put(g, name, ex + 6, ey - 12, 26, MED, Math.round(250 * a), IC, 0, .06f);
        put(g, more, ex + 6, ey + 28, 18, MED, Math.round(230 * a), CY, 0, .1f);
    }

    // ---- the weather outside, around the house ----

    private final float[] streaks = new float[4 * 110];

    /** Behind the house: stars on a clear night, a warm glow by day, cloud, and lightning. */
    private final double[] sunAt = {0, -90}, moonAt = {0, -90}, p2 = new double[2];
    /** The sun's way today, azimuth and height, while it is up. */
    private double[][] way = {};
    private long orbAt;
    private int wayDay = -1;

    /** The sun and moon on their real side of the house, high above it. */
    private void orbs(Canvas g, float a) {
        long ms = System.currentTimeMillis() + later;
        if (Math.abs(ms - orbAt) > 20_000) {
            orbAt = ms;
            Orbit.sun(ms, sunAt);
            Orbit.moon(ms, moonAt);
            if (ms > sunRise) sunRise = Orbit.rise(ms, false);
            if (ms > moonRise) moonRise = Orbit.rise(ms, true);
            facts(ms);
            int day = cal.get(Calendar.DAY_OF_YEAR);
            if (day != wayDay) {
                wayDay = day;
                long from = ms - (cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)) * 60_000L;
                List<double[]> w = new java.util.ArrayList<>();
                for (int i = 0; i < 96; i++) {
                    Orbit.sun(from + i * 900_000L, p2);
                    if (p2[1] > -.8) w.add(p2.clone());
                }
                way = w.toArray(new double[0][]);
            }
        }
        float dim = stats.temp != null && stats.code >= 3 ? .45f : 1; // behind cloud
        if (sunAt[1] > -.8) {
            for (double[] w : way) {
                float[] q = house.sky(w[0], w[1]);
                text.setColor(Math.round(110 * a) << 24 | AM & 0xFFFFFF);
                g.drawCircle(q[0], q[1], 2.2f, text);
            }
            float[] q = house.sky(sunAt[0], sunAt[1]);
            {
                float r = 27 + 6 * q[2], x = q[0], y = q[1];
                for (int i = 0; i < 4; i++) {
                    text.setColor(Math.round((i == 3 ? 235 : 30) * a * dim) << 24 | AM & 0xFFFFFF);
                    g.drawCircle(x, y, i == 3 ? r : r * (2.5f - .5f * i) + 3 * (float) Math.sin(t * .8f + i), text);
                }
            }
        }
        { // always there: while it is down, faint and low over its true side
            boolean up = moonAt[1] > -.1;
            float[] q = house.sky(moonAt[0], Math.max(-.7, moonAt[1]));
            float x = q[0], y = q[1], day = !up ? .5f : sunAt[1] > 0 ? .75f : 1;
            glow(g, x, y, 80, .35f * a * dim * day);
            moon(g, x, y, 23 + 3 * q[2], a * Math.max(.6f, dim) * day);
            moonLabel(g, a, x, y);
        }
    }

    private long sunRise, moonRise;
    private String[] moonFacts = {"", "", ""};
    private double moonPhase;
    private int moonSide;
    private final Path moonLit = new Path();

    private void facts(long ms) {
        moonPhase = Orbit.phase(ms);
        long set = Orbit.set(ms, true), full = Orbit.nextFull(ms);
        moonFacts = new String[] {Orbit.phaseName(ms).toUpperCase(Locale.US),
                Orbit.lit(ms) + "% lit  \u00b7  " + String.format(Locale.US, "%,d mi", Math.round(Orbit.miles(ms) / 1000) * 1000),
                (moonAt[1] <= -.1 ? moonRise == 0 ? "" : "Rises " + DateFormat.format("h:mm a", moonRise) + "  \u00b7  "
                        : set == 0 ? "" : "Sets " + DateFormat.format("h:mm a", set) + "  \u00b7  ") + "Full " + DateFormat.format("MMM d", full)};
    }

    /** Its real shape, as seen from here: the lit part on the right while it grows, on the left while it shrinks. */
    private void moon(Canvas g, float x, float y, float r, float a) {
        text.setColor(Math.round(50 * a) << 24 | 0xE4FBFF);
        g.drawCircle(x, y, r, text);
        boolean grows = moonPhase < 180;
        float in = r * (float) Math.cos(Math.toRadians(moonPhase)) * (grows ? 1 : -1);
        moonLit.rewind();
        for (int i = 0; i <= 24; i++) {
            double e = Math.PI * (i / 24.0 - .5);
            float px = x + (grows ? r : -r) * (float) Math.cos(e), py = y + r * (float) Math.sin(e);
            if (i == 0) moonLit.moveTo(px, py); else moonLit.lineTo(px, py);
        }
        for (int i = 24; i >= 0; i--) {
            double e = Math.PI * (i / 24.0 - .5);
            moonLit.lineTo(x + in * (float) Math.cos(e), y + r * (float) Math.sin(e));
        }
        moonLit.close();
        text.setColor(Math.round(235 * a) << 24 | 0xE4FBFF);
        g.drawPath(moonLit, text);
    }

    /** Beside the moon, clear of the sun; it stays on its side for as long as it fits there. */
    private void moonLabel(Canvas g, float a, float x, float y) {
        text.setLetterSpacing(0); text.setTypeface(MED);
        float w = 0;
        for (int i = 0; i < 3; i++) { text.setTextSize(i == 0 ? 20 : 17); w = Math.max(w, text.measureText(moonFacts[i]) + (i == 0 ? 20 : 0)); }
        w += 20;
        float h = 78, sx = 0, sy = -999;
        if (sunAt[1] > -.8) { float[] q = house.sky(sunAt[0], sunAt[1]); sx = q[0]; sy = q[1]; }
        float left = 0, top = 0;
        for (int k = 0; k < 4; k++) {
            int side = (moonSide + k) % 4;
            left = side == 0 ? x + 38 : side == 1 ? x - 38 - w : Math.max(606, Math.min(1354 - w, x - w / 2));
            top = side < 2 ? Math.max(20, Math.min(258 - h, y - h / 2)) : side == 2 ? y + 36 : y - 36 - h;
            boolean fits = left >= 604 && left + w <= 1356 && top >= 16 && top + h <= 262;
            boolean clear = sx < left - 48 || sx > left + w + 48 || sy < top - 48 || sy > top + h + 48;
            if (fits && clear) { moonSide = side; break; }
            if (k == 3) { left = x > 980 ? x - 38 - w : x + 38; top = Math.max(20, Math.min(258 - h, y - h / 2)); }
        }
        text.setColor(Math.round(170 * a) << 24 | 0x04121F);
        g.drawRect(left, top, left + w, top + h, text);
        put(g, moonFacts[0], left + 10, top + 24, 20, MED, Math.round(245 * a), 0xE4FBFF, 0, .04f);
        put(g, moonFacts[1], left + 10, top + 47, 17, MED, Math.round(225 * a), IC, 0, 0);
        put(g, moonFacts[2], left + 10, top + 68, 17, MED, Math.round(225 * a), IC, 0, 0);
    }

    /** For checks from adb: the sky so much later than now. */
    static long later;

    /** One that is down: its outline in a strip of its own under the house, on its true side, and when it comes up. */
    private void under(Canvas g, float a, double[] at, float y, int col, String name, long rise, String more) {
        float x = house.sky(at[0], -1)[0];
        String s = (rise == 0 ? name : name + " rises " + DateFormat.format("h:mm a", rise)) + more;
        text.setTypeface(MED); text.setTextSize(17); text.setLetterSpacing(0);
        float w = text.measureText(s), tx = x > 1050 ? x - 18 - w : x + 18;
        text.setColor(Math.round(190 * a) << 24 | 0x04121F);
        g.drawRect(Math.min(tx - 6, x - 14), y - 10, Math.max(tx + w + 6, x + 14), y + 10, text);
        line.setStrokeWidth(2);
        line.setColor(Math.round(190 * a) << 24 | col & 0xFFFFFF);
        g.drawCircle(x, y, 7.5f, line);
        text.setColor(Math.round(60 * a) << 24 | col & 0xFFFFFF);
        g.drawCircle(x, y, 7.5f, text);
        put(g, s, tx, y + 6, 17, MED, Math.round(215 * a), col, 0, 0);
    }

    private void heavens(Canvas g, float a) {
        if (stats.temp == null) return;
        int c = stats.code;
        if (c <= 2) {
            if (sunAt[1] < -6) {
                for (int i = 0; i < 46; i++) {
                    float x = 610 + (i * 397.3f) % 750, y = 60 + (i * 211.7f) % 380;
                    float b = .35f + .45f * (float) Math.sin(t * (.5f + i % 5 * .22f) + i * 2.1f);
                    if (b <= .05f) continue;
                    text.setColor(Math.round(230 * b * a) << 24 | IC & 0xFFFFFF);
                    g.drawCircle(x, y, 1.4f + i % 3 * .6f, text);
                }
            }
        }
        if (c >= 2 && c <= 48 || c >= 51) {
            for (int i = 0; i < 5; i++) {
                float x = 680 + ((i * 331 + t * (7 + i)) % 560), y = 120 + i % 3 * 42, e = clamp(Math.min(x - 680, 1240 - x) / 100);
                glow(g, x, y, 190, (c <= 2 ? .10f : .2f) * a * e);
                glow(g, x + 120, y + 22, 150, (c <= 2 ? .08f : .16f) * a * e);
            }
        }
        if (c >= 95) {
            float u = t % 6.5f;
            if (u < .12f || u > .22f && u < .3f) glow(g, 980, 200, 800, .8f * a);
        }
    }

    /** In front of it: rain, snow or fog. */
    private void falling(Canvas g, float a) {
        if (stats.temp == null) return;
        int c = stats.code;
        boolean snow = c >= 71 && c <= 77 || c == 85 || c == 86, rain = c >= 51 && !snow;
        if (rain) {
            int n = c <= 57 ? 40 : c == 65 || c == 82 || c >= 95 ? 110 : 75;
            for (int i = 0; i < n; i++) {
                float v = 900 + i % 7 * 90, y = (i * 173.7f + t * v) % 880 - 40, x = 640 + (i * 307.9f) % 740 - y * .04f, l = 26 + i % 4 * 7;
                streaks[4 * i] = x; streaks[4 * i + 1] = y; streaks[4 * i + 2] = x - l * .04f; streaks[4 * i + 3] = y + l;
            }
            text.setStrokeWidth(2);
            text.setColor(Math.round(105 * a) << 24 | 0x9FE9FF);
            g.drawLines(streaks, 0, 4 * n, text);
        } else if (snow) {
            text.setColor(Math.round(190 * a) << 24 | 0xEAFBFF);
            for (int i = 0; i < 80; i++) {
                float y = (i * 173.7f + t * (45 + i % 6 * 13)) % 870 - 10;
                g.drawCircle(630 + (i * 307.9f) % 700 + 26 * (float) Math.sin(t * .7f + i), y, 2 + i % 4, text);
            }
        } else if (c == 45 || c == 48) {
            for (int i = 0; i < 6; i++) glow(g, 720 + (i * 283 + t * 12) % 500, 740 + i % 2 * 60, 240, .2f * a);
        }
    }

    private String clock() {
        return DateFormat.format(DateFormat.is24HourFormat(getContext()) ? "H:mm" : "h:mm a", now).toString();
    }

    private void dust(Canvas g, boolean front) {
        for (float[] d : dust) {
            if (d[2] > 120 != front) continue;
            float y = ((d[1] - t * 9) % 1080 + 1080) % 1080, q = E / (E - d[2]);
            float x = 960 + (d[0] + (float) Math.sin(t * .4f + d[3]) * 22 - 960) * q;
            glow(g, x, 540 + (y - 540) * q, front ? 11 * q : 5, .25f + .45f * (.5f + .5f * (float) Math.sin(t * 1.4f + d[3])));
        }
    }

    /** Places what follows on the reactor's tilted axis, z units above its base. */
    private void tilt(Canvas g, float z, float size) {
        if (!DEEP) {
            g.translate(RX, RY);
            g.scale(size, size);
            return;
        }
        float a = .42f + .075f * swayX, p = -.24f + .03f * swayY, k = size * (1 + z / 2600);
        float sa = (float) Math.sin(a), sp = (float) Math.sin(p);
        mv[0] = (float) Math.cos(a) * k; mv[1] = 0; mv[2] = RX + z * sa;
        mv[3] = sa * sp * k; mv[4] = (float) Math.cos(p) * k; mv[5] = RY - z * sp;
        mv[6] = 0; mv[7] = 0; mv[8] = 1;
        mx.setValues(mv);
        g.concat(mx);
    }

    private void reactor(Canvas g, float b) {
        float breath = .5f + .5f * (float) Math.sin(t * 1.7f), size = ease(b / 1.1f);
        glow(g, RX, RY, R * (1.75f + .2f * breath) * size, .34f + .2f * breath);
        for (int n = 0; n < RING_ORDER.length; n++) {
            if (n == 2) core(g, breath, size);
            int i = RING_ORDER[n];
            float[] q = RINGS[i];
            float p = ease((b - i * .18f) / .9f);
            if (p <= 0) continue;
            for (int d = DEEP ? 3 : 0; d >= 0; d--) {
                g.save();
                tilt(g, q[6] - d * 9, p);
                g.rotate((float) Math.toDegrees(ang * q[5]));
                Bitmap m = d > 0 ? s.edge[i] : s.ring[i];
                pic.setAlpha(Math.round(255 * p));
                g.drawBitmap(m, -m.getWidth() / 2f, -m.getHeight() / 2f, pic);
                g.restore();
            }
        }
        if (DEEP) hoops(g, size);
    }

    private void core(Canvas g, float breath, float size) {
        for (int d = DEEP ? 4 : 0; d > 0; d--) {
            g.save();
            tilt(g, 20 - d * 10, size);
            fill.setColor(0xFF062A40);
            g.drawCircle(0, 0, R * .62f, fill);
            line.setColor((d == 4 ? 0x80000000 : 0x30000000) | CY);
            line.setStrokeWidth(2);
            g.drawCircle(0, 0, R * .62f, line);
            g.restore();
        }
        g.save();
        tilt(g, 20, size);
        pic.setAlpha(255);
        g.drawBitmap(s.core, -s.core.getWidth() / 2f, -s.core.getHeight() / 2f, pic);
        glow(g, -20, -30, R * .55f, .3f * breath);
        g.restore();
    }

    /** Two hoops tumbling around the reactor, brighter on the near side. */
    private void hoops(Canvas g, float size) {
        for (int h = 0; h < 2; h++) {
            float u = t * (.5f + h * .23f) + h * 1.7f + .8f, v = h == 1 ? 1.1f : .35f, r = R * 1.24f * size;
            float cu = (float) Math.cos(u), su = (float) Math.sin(u), cv = (float) Math.cos(v), sv = (float) Math.sin(v);
            float px = 0, py = 0;
            int near = 0, far = 0;
            for (int i = 0; i <= 72; i++) {
                double a = i * TAU / 72;
                float x = r * (float) Math.cos(a), w = r * (float) Math.sin(a), y = w * cu, z = w * su;
                float X = x * cv - y * sv, Y = x * sv + y * cv, q = E / (E - z), nx = RX + X * q, ny = RY + Y * q;
                if (i > 0) {
                    if (z > 0) { seg[near++] = px; seg[near++] = py; seg[near++] = nx; seg[near++] = ny; }
                    else if (X * X + Y * Y > R * R * .5f) { seg2[far++] = px; seg2[far++] = py; seg2[far++] = nx; seg2[far++] = ny; }
                }
                px = nx; py = ny;
            }
            line.setColor(0x59000000 | CY);
            line.setStrokeWidth(1.5f);
            g.drawLines(seg2, 0, far, line);
            line.setColor(0xC8000000 | CY);
            line.setStrokeWidth(3.2f);
            g.drawLines(seg, 0, near, line);
            double a = t * (1 + h * .3f);
            float x = r * (float) Math.cos(a), w = r * (float) Math.sin(a), y = w * cu;
            if (w * su > 0) glow(g, RX + x * cv - y * sv, RY + x * sv + y * cv, 26, .95f);
        }
    }

    private void tiles(Canvas g, float b) {
        int page = app / PAGE, first = page * PAGE, end = Math.min(s.apps.size(), first + PAGE);
        float dx = 4 * swayX, dy = 3 * swayY, head = ease(b - .8f);
        put(g, s.head[page], dx, dy, head);
        for (int i = 0; i < s.chips.size(); i++) if (chipLift[i] < .02f) put(g, s.chip[i], dx, dy, ease(b - 2.3f));
        for (int i = first; i < end; i++) {
            if (lift[i] >= .02f) continue;
            float p = ease((b - 1.1f - (i - first) * .09f) / .5f);
            if (p <= 0) continue;
            if (p < 1) {
                float q = E / (E + 900 * (1 - p));
                g.save();
                g.scale(q, q, 960, 540);
                put(g, s.tile[i], dx, dy, p);
                g.restore();
            } else put(g, s.tile[i], dx, dy, 1);
        }
        for (int pass = 0; pass < 2; pass++) { // the one rising is drawn last
            for (int i = first; i < end; i++) {
                if (lift[i] < .02f || (i == app && chip < 0) != (pass == 1)) continue;
                float p = ease((b - 1.1f - (i - first) * .09f) / .5f);
                raise(g, s.tile[i], s.tileUp[i], GX + i % COLS * DX + TW / 2, LIFT, lift[i], dx, dy, p);
            }
            for (int i = 0; i < s.chips.size(); i++) {
                if (chipLift[i] < .02f || (i == chip) != (pass == 1)) continue;
                raise(g, s.chip[i], s.chipUp[i], GX + i * CHD + CHW / 2, CHLIFT, chipLift[i], dx, dy, ease(b - 2.3f));
            }
        }
    }

    /** Between the resting picture and the popped-out one, growing toward the viewer. */
    private void raise(Canvas g, Pic low, Pic high, float x, float by, float q, float dx, float dy, float alpha) {
        float z = depth(x), small = (E - z - by) / (E - z), k = small + (1 - small) * q;
        if (q < .7f) put(g, low, dx, dy, alpha);
        g.save();
        g.translate(dx * (1 + q), dy * (1 + q));
        g.scale(k, k, 960, 540);
        put(g, high, 0, 0, alpha * Math.min(1, q * 1.6f));
        g.restore();
    }

    private void words(Canvas g, float b) {
        float a = ease(b - .6f), dx = 2 * swayX, dy = 1.5f * swayY;
        int A = Math.round(245 * a);
        String clock = clock();
        if (DEEP) put(g, clock, 104 - dx, 158, 72, THIN, Math.round(120 * a), 0x084664, 0, .02f);
        put(g, clock, 100 + dx, 152 + dy, 72, THIN, A, IC, 0, .02f);
        put(g, DateFormat.format("EEEE, MMMM d", now).toString().toUpperCase(Locale.US), 104 + dx, 192 + dy, 20, MED, A, CY, 0, .16f);
        if (stats.temp != null) {
            sky(g, 520 + dx, 130 + dy, a);
            put(g, stats.temp, 566 + dx, 150 + dy, 56, LIGHT, A, IC, 0, 0);
            put(g, stats.sky, 492 + dx, 192 + dy, 18, MED, A, CY, 0, .08f);
            put(g, stats.range, 492 + dx, 220 + dy, 18, MED, A, IC, 0, 0);
        }
        a = clamp(b - 1.4f);
        A = Math.round(245 * a);
        if (A == 0) return;
        int h = cal.get(Calendar.HOUR_OF_DAY), n = Math.max(0, (int) ((t - typedAt) * 22));
        String hi = (h < 5 ? "Good evening" : h < 12 ? "Good morning" : h < 18 ? "Good afternoon" : "Good evening") + (k.name.isEmpty() ? "." : ", " + k.name + ".");
        put(g, hi.substring(0, Math.min(n, hi.length())) + (n < hi.length() + 12 && n % 6 < 3 ? "_" : ""), 100, 822, 34, LIGHT, A, IC, 0, 0);
        if (k.has("speed")) {
        put(g, "Internet", 100, 868, 18, MED, A, CY, 0, 0);
        String mb = stats.speed == null ? "checking" : stats.speed;
        text.setTextSize(20);
        text.setTypeface(MED);
        text.setLetterSpacing(0);
        put(g, mb, 658 - text.measureText(mb), 868, 20, MED, A, IC, 0, 0);
        curve(g, a);
        }
        column(g, 0, "Memory", stats.memoryUsed, stats.memory, A);
        column(g, 1, "Storage", stats.storageUsed, stats.storage, A);
        column(g, 2, "Wi-Fi", stats.wifiLevel, stats.wifi, A);
    }

    private void column(Canvas g, int i, String name, float v, String value, int A) {
        float x = 100 + i * 196, p = ease((t - typedAt - .5f - i * .12f) / .8f);
        put(g, name, x, 946, 18, MED, A, CY, 0, 0);
        fill.setColor(Math.round(A * .2f) << 24 | CY);
        g.drawRect(x, 955, x + 166, 961, fill);
        fill.setColor(A << 24 | CY);
        g.drawRect(x, 955, x + 166 * v * p, 961, fill);
        put(g, value, x, 984, 18, MED, A, IC, 0, 0);
    }

    /** The last speed test, with a pulse of light travelling along it. */
    private void curve(Canvas g, float a) {
        float[] c = stats.curve;
        int n = 0;
        float px = 100, py = 912 - 30 * (c == null ? .1f : c[0]);
        for (int i = 1; i <= 40; i++) {
            float x = 100 + i * 558 / 40f, y = 912 - 30 * (c == null ? .1f + .05f * (float) Math.sin(i * .6f - t * 4) : c[i]);
            seg[n++] = px; seg[n++] = py; seg[n++] = x; seg[n++] = y;
            fill.setColor(Math.round(a * 45) << 24 | CY);
            g.drawRect(px, y, x, 912, fill);
            px = x; py = y;
        }
        line.setColor(Math.round(a * 255) << 24 | CY);
        line.setStrokeWidth(2.5f);
        g.drawLines(seg, 0, n, line);
        int at = Math.min(39, (int) (t * .3f % 1 * 40));
        glow(g, seg[at * 4], seg[at * 4 + 1], 16, a);
    }

    private void sky(Canvas g, float x, float y, float a) {
        int code = stats.code, A = Math.round(a * 250);
        if (code <= 2) {
            fill.setColor(A << 24 | (stats.day ? AM : IC));
            g.drawCircle(x, y, 16, fill);
            if (stats.day) {
                line.setColor(A << 24 | AM);
                line.setStrokeWidth(3);
                for (int i = 0; i < 8; i++) {
                    float c = (float) Math.cos(t * .25f + i * TAU / 8), d = (float) Math.sin(t * .25f + i * TAU / 8);
                    g.drawLine(x + 24 * c, y + 24 * d, x + 31 * c, y + 31 * d, line);
                }
            }
        }
        if (code == 0) return;
        for (int p = 0; p < 2; p++) { // outline, then body
            fill.setColor(p == 0 ? A << 24 | IC : A << 24 | 0x0A3A55);
            float r = p == 0 ? 2.5f : 0, cx = x + (code <= 2 ? 14 : 0), cy = y + (code <= 2 ? 14 : 2);
            g.drawCircle(cx - 13, cy + 3, 11 + r, fill);
            g.drawCircle(cx + 1, cy - 5, 14 + r, fill);
            g.drawCircle(cx + 15, cy + 3, 11 + r, fill);
            g.drawRect(cx - 13, cy - 2 - r, cx + 15, cy + 14 + r, fill);
        }
        if (code > 48) {
            line.setColor(A << 24 | CY);
            line.setStrokeWidth(3);
            for (int i = 0; i < 3; i++) {
                float d = (t * 1.6f + i * .35f) % 1 * 14;
                g.drawLine(x - 10 + i * 11, y + 20 + d, x - 13 + i * 11, y + 28 + d, line);
            }
        }
    }

    /** The connector, the chosen logo above the core, and the launch effect. */
    private void centre(Canvas g, float b, float l) {
        Entry e = current();
        float a = ease(b - 2.4f), x, y, z;
        if (chip >= 0) { x = GX + chip * CHD; y = CHY + CHH / 2; }
        else { x = GX + app % COLS * DX; y = GY + (app % PAGE) / COLS * DY + TH / 2; }
        z = depth(GX);
        float q = E / (E - z), ex = 960 + (GX - 34 - 960) * q, ey = 540 + (y - 540) * q;
        if (l > 2.6f) {
            line.setColor(Math.round(230 * a) << 24 | AM);
            line.setStrokeWidth(2);
            float sx = RX + R * 1.3f;
            g.drawLine(sx, RY, sx + 22, RY, line);
            g.drawLine(sx + 22, RY, ex - 26, ey, line);
            g.drawLine(ex - 26, ey, ex, ey, line);
        }
        float go = l < 2.6f ? ease(l / .5f) : 1;
        boolean fly = go < 1 && e.logo != null && chip < 0;
        if (fly) {
            float fx = x + TW / 2, up = E / (E - depth(fx) - LIFT), fromX = 960 + (fx - 960) * up, fromY = 540 + (y - 540) * up;
            float cx = fromX + (RX + (DEEP ? 25 : 0) - fromX) * go, cy = fromY + (RY + (DEEP ? 14 : 0) - fromY) * go, big = 1.1f + .9f * (float) Math.sin(go * Math.PI);
            glow(g, cx, cy, 230, .8f);
            logo(g, tint, e.logo, cx, cy, 196 * big, 110 * big, 0xFFFFFFFF);
        } else {
            boolean named = named(e);
            int A = Math.round(255 * a);
            for (int p = DEEP ? 0 : 1; p < 2; p++) { // its shadow on the core, then the thing itself, floating
                g.save();
                tilt(g, p == 0 ? 22 : 66, 1);
                int c = p == 0 ? Math.round(A * .75f) << 24 | 0x021019 : A << 24 | 0xFFFFFF;
                if (chip >= 0) {
                    fit(g, text, e.label, 0, e.device == null ? 14 : 0, 40, 200, LIGHT, c >>> 24, c, .03f);
                    if (e.device != null) fit(g, text, e.device, 0, 38, 22, 190, MED, c >>> 24, p == 0 ? c : AM, .03f);
                } else {
                    if (e.logo != null) logo(g, tint, e.logo, 0, named ? -20 : 0, 204, named ? 88 : 118, c);
                    else words(g, text, letters(e.label), 0, 14, 72, THIN, c >>> 24, c, 1, .02f);
                    if (named) fit(g, text, e.label, 0, 62, 22, 190, MED, c >>> 24, p == 0 ? c : IC, .06f);
                }
                g.restore();
            }
        }
        if (l > .45f && l < 2.6f) {
            for (int i = 0; i < 3; i++) {
                float p = clamp(l - .45f - i * .16f);
                if (p <= 0 || p >= 1) continue;
                g.save();
                tilt(g, 120 + p * 300, 1);
                line.setColor(Math.round((1 - p) * 205) << 24 | CY);
                line.setStrokeWidth(16 * (1 - p) + 2);
                g.drawCircle(0, 0, R + p * 1500, line);
                g.restore();
            }
            glow(g, RX, RY, 700, 1 - (l - .45f) * 2.4f);
        }
    }

    /** Logos speak for themselves; a name is shown only where the picture does not say it. */
    private static boolean named(Entry e) {
        return e.logo == null || "com.apple.airplay.amazon.airplay".equals(e.id);
    }

    private void put(Canvas g, String t, float x, float y, float size, Typeface f, int a, int col, int align, float space) {
        words(g, text, t, x, y, size, f, a, col, align, space);
    }

    private static void logo(Canvas g, Paint p, Bitmap b, float cx, float cy, float w, float h, int color) {
        // Same visual weight for wide and square logos: cap the area as well as the sides.
        float k = Math.min(Math.min(w / b.getWidth(), h / b.getHeight()),
                (float) Math.sqrt(w * h * .56f / (b.getWidth() * (float) b.getHeight())));
        float hw = b.getWidth() * k / 2, hh = b.getHeight() * k / 2;
        p.setColor(color);
        g.drawBitmap(b, null, new RectF(cx - hw, cy - hh, cx + hw, cy + hh), p);
    }

    private static String letters(String label) {
        String[] w = label.trim().split("\\s+");
        return (w.length > 1 && !w[1].isEmpty() ? w[0].substring(0, 1) + w[1].substring(0, 1)
                : label.substring(0, Math.min(2, label.length()))).toUpperCase(Locale.US);
    }

    /** align: 0 left, 1 centre. */
    private static void words(Canvas g, TextPaint p, String t, float x, float y, float size, Typeface f, int a, int col, int align, float space) {
        p.setTypeface(f);
        p.setTextSize(size);
        p.setLetterSpacing(space);
        p.setColor(a << 24 | col & 0xFFFFFF);
        p.setTextAlign(align == 1 ? Paint.Align.CENTER : Paint.Align.LEFT);
        g.drawText(t, x, y, p);
    }

    private static void fit(Canvas g, TextPaint p, String t, float cx, float y, float size, float max, Typeface f, int a, int col, float space) {
        p.setTypeface(f);
        p.setTextSize(size);
        p.setLetterSpacing(space);
        words(g, p, TextUtils.ellipsize(t, p, max, TextUtils.TruncateAt.END).toString(), cx, y, size, f, a, col, 1, space);
    }

    // ---- preparing the pictures (off the UI thread) ----

    static Scene render(List<Entry> apps, List<Entry> chips) {
        long t0 = SystemClock.uptimeMillis();
        Scene s = new Scene();
        s.apps = apps;
        s.chips = chips;
        s.bg = still(background());
        int pages = Math.max(1, (apps.size() + PAGE - 1) / PAGE);
        s.head = new Pic[pages];
        for (int i = 0; i < pages; i++) s.head[i] = head(i, pages);
        s.tile = new Pic[apps.size()];
        s.tileUp = new Pic[apps.size()];
        for (int i = 0; i < apps.size(); i++) {
            float x = GX + i % COLS * DX, y = GY + (i % PAGE) / COLS * DY;
            s.tile[i] = panel(apps.get(i), x, y, TW, TH, false);
            s.tileUp[i] = panel(apps.get(i), x, y, TW, TH, true);
        }
        s.chip = new Pic[chips.size()];
        s.chipUp = new Pic[chips.size()];
        for (int i = 0; i < chips.size(); i++) {
            s.chip[i] = panel(chips.get(i), GX + i * CHD, CHY, CHW, CHH, false);
            s.chipUp[i] = panel(chips.get(i), GX + i * CHD, CHY, CHW, CHH, true);
        }
        for (int i = 0; i < RINGS.length; i++) {
            float[] q = RINGS[i];
            int size = (int) Math.ceil(2 * (R * q[0] + 26));
            RectF o = new RectF(size / 2f - R * q[0], size / 2f - R * q[0], size / 2f + R * q[0], size / 2f + R * q[0]);
            Bitmap lit = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888), dim = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas a = new Canvas(lit), b = new Canvas(dim);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(q[3]);
            p.setColor(Math.round(255 * q[4]) << 24 | 0x0B4A68);
            for (int n = 0; n < q[1]; n++) {
                Path w = new Path();
                w.addArc(o, n * 360 / q[1], 360 / q[1] * (1 - q[2]));
                neon(a, w, CY, q[4], q[3], 10);
                b.drawPath(w, p);
            }
            if (i == 2) { Path w = new Path(); w.addArc(o, 120, 28); neon(a, w, AM, .95f, 5, 8); }
            s.ring[i] = still(lit);
            s.edge[i] = still(dim);
        }
        Bitmap gl = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        p.setShader(new RadialGradient(128, 128, 128, new int[] {0xFF000000 | CY, 0x47000000 | CY, CY}, new float[] {0, .4f, 1}, Shader.TileMode.CLAMP));
        new Canvas(gl).drawRect(0, 0, 256, 256, p);
        s.glow = still(gl);
        float r = R * .62f;
        int size = (int) (2 * r + 40);
        Bitmap co = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas g = new Canvas(co);
        g.translate(size / 2f, size / 2f);
        p.setShader(new RadialGradient(-30, -40, r * 1.2f, new int[] {0xFF1A6A8E, 0xFF083048, 0xFF02121F}, new float[] {0, .55f, 1}, Shader.TileMode.CLAMP));
        g.drawCircle(0, 0, r, p);
        Path rim = new Path();
        rim.addCircle(0, 0, r, Path.Direction.CW);
        neon(g, rim, IC, .9f, 3, 10);
        s.core = still(co);
        Log.i("jarvis", "pictures ready in " + (SystemClock.uptimeMillis() - t0) + " ms");
        return s;
    }

    /** Moves the finished picture to graphics memory, so it is not kept twice. */
    private static Bitmap still(Bitmap b) {
        Bitmap h = b.copy(Bitmap.Config.HARDWARE, false);
        if (h == null) return b;
        b.recycle();
        return h;
    }

    private static float px(float x, float z) { return 960 + (x - 960) * E / (E - z); }
    private static float py(float y, float z) { return 540 + (y - 540) * E / (E - z); }

    /** Lays a flat w by h picture at x, y into the scene, its left edge z0 near and its right edge z1. */
    private static Matrix lay(float x, float y, float w, float h, float z0, float z1) {
        float ax = px(x, z0), ay = py(y, z0), bx = px(x + w, z1), b = py(y, z1), cx = px(x, z0), c = py(y + h, z0);
        Matrix m = new Matrix();
        m.setValues(new float[] {(bx - ax) / w, (cx - ax) / h, ax, (b - ay) / w, (c - ay) / h, ay, 0, 0, 1});
        return m;
    }

    /** One thick glass panel in perspective: an app tile, or a button when it is low. */
    private static Pic panel(Entry e, float x, float y, float w, float h, boolean up) {
        boolean button = h < 100;
        float rise = up ? button ? CHLIFT : LIFT : 0, z0 = depth(x) + rise, z1 = depth(x + w) + rise;
        float thick = !DEEP ? 0 : button ? 26 : up ? 56 : 34, pad = up ? 74 : 26, k = button ? 0 : 26;
        float x0 = Math.min(px(x, z0 - thick), px(x, z1)) - pad, x1 = Math.max(px(x + w, z1), px(x + w, z0 - thick)) + pad;
        float y0 = Math.min(py(y, z1), py(y, z0 - thick)) - pad, y1 = Math.max(py(y + h, z1), py(y + h, z0 - thick)) + pad;
        x0 = (float) Math.floor(x0); y0 = (float) Math.floor(y0);
        Bitmap b = Bitmap.createBitmap((int) Math.ceil(x1 - x0), (int) Math.ceil(y1 - y0), Bitmap.Config.ARGB_8888);
        Canvas g = new Canvas(b);
        g.translate(-x0, -y0);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        float[] o = {k, 0, w, 0, w, h - k, w - k, h, 0, h, 0, k}, front = o.clone(), back = o.clone();
        Matrix face = lay(x, y, w, h, z0, z1);
        face.mapPoints(front);
        lay(x, y, w, h, z0 - thick, z1 - thick).mapPoints(back);
        if (up && DEEP) {
            Path sh = shape(back);
            p.setColor(0xD0000000);
            p.setMaskFilter(new BlurMaskFilter(24, BlurMaskFilter.Blur.NORMAL));
            g.save();
            g.translate(0, 16);
            g.drawPath(sh, p);
            g.restore();
            p.setMaskFilter(null);
        }
        Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(1);
        edge.setColor(0x60000000 | CY);
        float lum = up ? 1.35f : .75f;
        for (int i = 0; DEEP && i < 6; i++) {
            int j = (i + 1) % 6;
            Path side = new Path();
            side.moveTo(front[2 * i], front[2 * i + 1]);
            side.lineTo(front[2 * j], front[2 * j + 1]);
            side.lineTo(back[2 * j], back[2 * j + 1]);
            side.lineTo(back[2 * i], back[2 * i + 1]);
            side.close();
            float dy = o[2 * j + 1] - o[2 * i + 1], v = lum * (.55f + .45f * (dy > 0 ? 1 : dy < 0 ? .25f : .6f));
            p.setColor(0xFF000000 | (int) (14 * v) << 16 | Math.min(255, (int) (100 * v)) << 8 | Math.min(255, (int) (140 * v)));
            g.drawPath(side, p);
            g.drawPath(side, edge);
        }
        g.save();
        g.concat(face);
        Path out = shape(o);
        if (up) {
            p.setColor(0x90000000 | CY);
            p.setMaskFilter(new BlurMaskFilter(20, BlurMaskFilter.Blur.OUTER));
            g.drawPath(out, p);
            p.setMaskFilter(null);
        }
        p.setColor(0xFF000000);
        p.setShader(new LinearGradient(0, 0, w * .5f, h, up ? new int[] {0xFF2AA3D0, 0xFF10658C, 0xFF0A4766}
                : new int[] {0xFF0D4666, 0xFF07293F, 0xFF041A2A}, new float[] {0, .47f, 1}, Shader.TileMode.CLAMP));
        g.drawPath(out, p);
        p.setShader(null);
        g.save();
        g.clipPath(out);
        Path gloss = new Path();
        gloss.lineTo(w * .72f, 0); gloss.lineTo(w * .3f, h); gloss.lineTo(0, h); gloss.close();
        p.setColor(0x0EFFFFFF);
        g.drawPath(gloss, p);
        g.restore();
        neon(g, out, up ? IC : CY, up ? 1 : .7f, up ? 4 : 2, up ? 10 : 7);
        g.restore();
        TextPaint t = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        Paint tint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        for (int i = button || !DEEP ? 1 : 0; i < 2; i++) { // the logo's shadow on the glass, then the logo above it
            float z = !DEEP ? 0 : i == 0 ? 2 : button ? 6 : up ? 40 : 14;
            int c = i == 0 ? 0xB0021019 : up ? 0xFFFFFFFF : button ? 0xF2000000 | IC : 0xFF8FE6FF;
            g.save();
            g.concat(lay(x, y, w, h, z0 + z, z1 + z));
            if (i == 0) g.translate(5, 7);
            if (button) {
                fit(g, t, e.label, w / 2, e.device == null ? 42 : 30, 19, w - 20, MED, 0xFF, c, .08f);
                if (e.device != null) fit(g, t, e.device, w / 2, 55, 17, w - 20, MED, 0xFF, "Empty".equals(e.device) ? up ? 0xFFFFFF : 0x6FBBD0 : AM, 0);
            } else {
                boolean named = named(e);
                if (e.logo != null) logo(g, tint, e.logo, w / 2, h / 2 - (named ? 20 : 0), 180, named ? 72 : 100, c);
                else words(g, t, letters(e.label), w / 2, 88, 58, THIN, c >>> 24, c, 1, .02f);
                if (named) fit(g, t, e.label, w / 2, 140, 20, w - 30, MED, c >>> 24, c, .04f);
            }
            g.restore();
        }
        return new Pic(b, x0, y0);
    }

    private static Path shape(float[] o) {
        Path p = new Path();
        p.moveTo(o[0], o[1]);
        for (int i = 2; i < o.length; i += 2) p.lineTo(o[i], o[i + 1]);
        p.close();
        return p;
    }

    private static Pic head(int page, int pages) {
        Bitmap b = Bitmap.createBitmap(1130, 80, Bitmap.Config.ARGB_8888);
        Canvas g = new Canvas(b);
        g.translate(-770, -130);
        float z = depth(GX), end = GX + 3 * DX + TW;
        words(g, new TextPaint(Paint.ANTI_ALIAS_FLAG), "APPLICATIONS" + (pages > 1 ? "  " + (page + 1) + "/" + pages : ""),
                px(GX, z), py(172, z), 22, MED, 0xF2, IC, 0, .28f);
        Path u = new Path();
        u.moveTo(px(GX, z), py(190, z));
        u.lineTo(px(end, depth(end)), py(190, depth(end)));
        neon(g, u, CY, .8f, 2, 6);
        return new Pic(b, 770, 130);
    }

    private static Bitmap background() {
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        Canvas g = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        g.drawColor(BG);
        p.setShader(new RadialGradient(960, 480, 1150, new int[] {0xFF0A3352, 0xFF041626, BG}, new float[] {0, .45f, 1}, Shader.TileMode.CLAMP));
        g.drawRect(0, 0, 1920, 1080, p);
        Path hex = new Path();
        for (int r = 0; r < 28; r++) for (int c = 0; c < 41; c++) {
            float x = c * 47 + (r % 2 == 1 ? 23.5f : 0), y = r * 41;
            for (int i = 0; i < 4; i++) {
                double a = Math.PI / 6 + i * Math.PI / 3;
                float hx = x + 27 * (float) Math.cos(a), hy = y + 27 * (float) Math.sin(a);
                if (i == 0) hex.moveTo(hx, hy); else hex.lineTo(hx, hy);
            }
        }
        Paint l = new Paint(Paint.ANTI_ALIAS_FLAG);
        l.setStyle(Paint.Style.STROKE);
        l.setStrokeWidth(1);
        l.setColor(0x10000000 | CY);
        g.drawPath(hex, l);
        l.setColor(0x2B000000 | CY);
        l.setStrokeWidth(1.5f);
        if (DEEP) for (int x = -1200; x <= 3120; x += 120) g.drawLine(px(x, -1500), py(1080, -1500), px(x, 420), py(1080, 420), l);
        if (DEEP) for (int z = -1500; z <= 420; z += 120) g.drawLine(0, py(1080, z), 1920, py(1080, z), l);
        float[][] layer = {{-90, .22f, 1.5f}, {-45, .35f, 1.5f}, {0, .8f, 2.5f}};
        for (float[] q : layer) if (DEEP || q[0] == 0) for (int m = 0; m < 2; m++) {
            g.save();
            float k = E / (E - q[0]);
            g.scale(k, k, 960, 540);
            if (m == 1) g.scale(-1, 1, 960, 0);
            Path f = new Path();
            f.moveTo(56, 240); f.lineTo(56, 88); f.lineTo(90, 54); f.lineTo(420, 54);
            f.moveTo(56, 840); f.lineTo(56, 992); f.lineTo(90, 1026); f.lineTo(420, 1026);
            neon(g, f, CY, q[1], q[2], 6);
            g.restore();
        }
        return b;
    }

    private static void neon(Canvas g, Path o, int color, float a, float w, float blur) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(Math.round(a * 150) << 24 | (color == IC ? CY : color));
        p.setStrokeWidth(w * 1.6f);
        p.setMaskFilter(new BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL));
        g.drawPath(o, p);
        p.setMaskFilter(null);
        p.setStrokeWidth(w);
        p.setColor(Math.round(a * 255) << 24 | color);
        g.drawPath(o, p);
    }
}
