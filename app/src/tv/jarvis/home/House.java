package tv.jarvis.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/** The house as a turning hologram. The model is res/raw/house.txt, in feet. */
final class House {
    private static final class Face {
        float[] p;
        /** Corner numbers, three to a triangle. */
        short[] tri;
        boolean roof;
        float k, nx, ny, nz, depth;
        final float[][] lines = new float[4][];
        final List<float[]> windows = new ArrayList<>();
        final List<Integer> number = new ArrayList<>();
        final List<float[]> loose = new ArrayList<>();
        final List<Integer> kind = new ArrayList<>();
    }

    private static final int[] INK = {0xBF35D6FF, 0xF2D6F8FF, 0xF2FFB347, 0x3835D6FF};
    private static final float[] WIDTH = {1.6f, 1.8f, 2.2f, 1};
    private static final float TILT = .34f, MID = 21;

    private final List<Face> faces = new ArrayList<>();
    private static House one;
    private volatile boolean ready;
    private int windows;
    /** Which windows glow, one bit each, and how far up the garage door is, 0 to 1. */
    long lit;
    float open = 0;
    private static final short[] QUAD = {0, 1, 2, 0, 2, 3};
    private final List<float[]> lot = new ArrayList<>();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] q = new float[3], buf = new float[2400], xy = new float[128], rim = new float[256];
    private float cx, by, s, ca, sa;
    private final float[] view = new float[11];
    private final int[] flat = new int[128];
    private float ct, st, mid = MID, midX = 14.4f;

    /** Read once, off the UI thread; draws nothing until then. */
    static House get(Context c) {
        if (one == null) {
            House h = one = new House();
            Context app = c.getApplicationContext();
            new Thread(() -> { h.load(app); h.ready = true; }, "house").start();
        }
        return one;
    }

    private House() {
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.SQUARE);
    }

    private void load(Context c) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getResources().openRawResource(R.raw.house)))) {
            Face f = null;
            for (String l; (l = r.readLine()) != null; ) {
                String[] w = l.split(" ");
                int from = w[0].equals("F") ? 3 : 2;
                float[] v = new float[w.length - from];
                for (int i = 0; i < v.length; i++) v[i] = Float.parseFloat(w[i + from]);
                if (w[0].equals("F")) {
                    f = new Face();
                    f.p = v;
                    f.roof = w[1].equals("1");
                    f.k = Float.parseFloat(w[2]);
                    float ax = v[3] - v[0], ay = v[4] - v[1], az = v[5] - v[2], bx = v[6] - v[0], b = v[7] - v[1], bz = v[8] - v[2];
                    float nx = ay * bz - az * b, ny = az * bx - ax * bz, nz = ax * b - ay * bx, m = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                    if (m > 0) { f.nx = nx / m; f.ny = ny / m; f.nz = nz / m; }
                    f.tri = triangles(f);
                    faces.add(f);
                    if (front == null) front = f;
                } else if (w[0].equals("L") && f != null) {
                    f.loose.add(v);
                    f.kind.add(Integer.parseInt(w[1]));
                } else if (w[0].equals("W") && f != null) {
                    f.windows.add(v);
                    f.number.add(windows++);
                } else lot.add(v);
            }
        } catch (IOException | RuntimeException e) {
            android.util.Log.e("jarvis", "no house", e);
        }
        for (Face f : faces) {
            for (int k = 0; k < 4; k++) {
                int n = 0;
                for (int i = 0; i < f.kind.size(); i++) if (f.kind.get(i) == k) n++;
                f.lines[k] = new float[n * 6];
                n = 0;
                for (int i = 0; i < f.kind.size(); i++) if (f.kind.get(i) == k) System.arraycopy(f.loose.get(i), 0, f.lines[k], 6 * n++, 6);
            }
            f.loose.clear();
            f.kind.clear();
        }
        float x0 = 0, x1 = 1, z0 = 0, z1 = 1;
        for (Face f : faces) for (int i = 0; i < f.p.length; i += 3) {
            x0 = Math.min(x0, f.p[i]); x1 = Math.max(x1, f.p[i]); z0 = Math.min(z0, f.p[i + 2]); z1 = Math.max(z1, f.p[i + 2]);
        }
        float[][] k = new float[8][];
        for (int i = 0; i < 8; i++) k[i] = new float[] {(i & 1) == 0 ? x0 : x1, (i & 2) == 0 ? 0 : 20, (i & 4) == 0 ? z0 : z1};
        keep = k;
    }

    /** Cuts the face into triangles, which the TV's graphics chip fills far faster than a path. */
    private static short[] triangles(Face f) {
        int n = f.p.length / 3, k = 0;
        float ax = Math.abs(f.nx), ay = Math.abs(f.ny), az = Math.abs(f.nz);
        int a = ax >= ay && ax >= az ? 1 : 0, b = az > ax && az > ay ? 1 : 2; // drop the axis it faces
        List<Integer> left = new ArrayList<>();
        float area = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            area += f.p[3 * i + a] * f.p[3 * j + b] - f.p[3 * j + a] * f.p[3 * i + b];
            left.add(i);
        }
        short[] out = new short[3 * (n - 2)];
        while (left.size() > 2) {
            int m = left.size(), ear = 0;
            for (int i = 0; i < m; i++) {
                int u = left.get((i + m - 1) % m), v = left.get(i), w = left.get((i + 1) % m);
                boolean ok = turn(f.p, a, b, u, v, w) * area > 0;
                for (int q = 0; ok && q < m; q++) {
                    int x = left.get(q);
                    if (x == u || x == v || x == w) continue;
                    ok = !(turn(f.p, a, b, u, v, x) * area >= 0 && turn(f.p, a, b, v, w, x) * area >= 0 && turn(f.p, a, b, w, u, x) * area >= 0);
                }
                if (ok) { ear = i; break; }
            }
            out[k++] = (short) (int) left.get((ear + m - 1) % m);
            out[k++] = (short) (int) left.get(ear);
            out[k++] = (short) (int) left.get((ear + 1) % m);
            left.remove(ear);
        }
        return out;
    }

    private static float turn(float[] p, int a, int b, int i, int j, int k) {
        return (p[3 * j + a] - p[3 * i + a]) * (p[3 * k + b] - p[3 * i + b]) - (p[3 * j + b] - p[3 * i + b]) * (p[3 * k + a] - p[3 * i + a]);
    }

    /**
     * Where something in the sky stands on the screen: always above the roof, on its true side as the house turns, and
     * the higher the higher it stands. q[2] is above zero on the near side.
     */
    float[] sky(double azimuth, double height) {
        double r = Math.toRadians(azimuth - Orbit.FRONT), e = Math.toRadians(height);
        float x = (float) (-Math.sin(r) * Math.cos(e)), z = (float) (Math.cos(r) * Math.cos(e));
        float u = x * ca + z * sa, v = z * ca - x * sa;
        q[0] = 980 + 330 * u;
        // Under the horizon: under the house.
        q[1] = height > -.8 ? 225 - 170 * (float) Math.sin(e) : 790 - 50 * (float) Math.sin(e);
        q[2] = v;
        return q;
    }

    private void at(float x, float y, float z) {
        x -= midX; z += mid;
        float u = x * ca + z * sa, v = z * ca - x * sa, yy = y * ct - v * st, d = v * ct + y * st, k = 130 / (130 - d);
        q[0] = cx + u * s * k;
        q[1] = by - yy * s * k;
        q[2] = d;
    }

    /** Points the camera; {@link #draw} and the cars use what it set. */
    void aim(float cx, float by, float s, float angle) {
        angle -= .6f * (float) Math.sin(angle - .1f); // lingers at the front
        // Down to the cars' level, and close, while the front comes round.
        float near = Math.max(0, Math.min(1, ((float) Math.cos(angle - .1f) - .25f) / .5f));
        near = near * near * (3 - 2 * near);
        mid = 21 - 33 * near;
        midX = 14.4f + 9.6f * near;
        ct = (float) Math.cos(TILT - .2f * near);
        st = (float) Math.sin(TILT - .2f * near);
        this.cx = cx - 85 * Math.max(0, (float) Math.sin(angle)) * (1 - near);
        this.by = by + 55 * near;
        this.s = s * (1 + 1.45f * near);
        ca = (float) Math.cos(angle); sa = (float) Math.sin(angle);
        close = near;
        // Whatever the turn, keep the house and cars whole and clear of the clock.
        float lo = 1e9f, hi = -1e9f;
        float keepX = this.cx, keepS = this.s;
        this.cx = 0; this.s = 1;
        for (float[] c : keep) {
            at(c[0], c[1], c[2]);
            lo = Math.min(lo, q[0]); hi = Math.max(hi, q[0]);
        }
        for (float[] p : park) {
            if (p[0] == 0 || p[2] < 0) continue;
            float w = p[4] != 0 ? 8.6f : 4, d = p[4] != 0 ? 4 : 8.6f;
            for (int i = 0; i < 8; i++) {
                at(p[1] + ((i & 1) == 0 ? -w : w), i < 4 ? 0 : 6, p[2] + ((i & 2) == 0 ? -d : d));
                lo = Math.min(lo, q[0]); hi = Math.max(hi, q[0]);
            }
        }
        this.s = Math.min(keepS, (RIGHT - LEFT) / (hi - lo));
        // The sky above the roof belongs to the sun.
        float top = 1e9f;
        for (float[] c : ridge()) { at(c[0], c[1], c[2]); top = Math.min(top, q[1]); }
        if (top < SKY) this.s *= (this.by - SKY) / (this.by - top);
        this.cx = Math.max(LEFT - lo * this.s, Math.min(RIGHT - hi * this.s, keepX));
    }

    private static final float SKY = 262;
    private float[][] ridge;

    /** The highest points of the roof. */
    private float[][] ridge() {
        if (ridge != null) return ridge;
        if (!ready) return new float[0][];
        float high = 0;
        List<float[]> o = new ArrayList<>();
        synchronized (faces) {
            for (Face f : faces) for (int i = 1; i < f.p.length; i += 3) high = Math.max(high, f.p[i]);
            for (Face f : faces) for (int i = 0; i < f.p.length; i += 3) if (f.p[i + 1] > high * .72f) o.add(new float[] {f.p[i], f.p[i + 1], f.p[i + 2]});
        }
        return ridge = o.toArray(new float[0][]);
    }

    private static final float LEFT = 600, RIGHT = 1360;
    /** Corners of the box around the house, found when it is read. */
    private volatile float[][] keep = {{-1, 0, 1}, {29.8f, 0, 1}};
    /** 0 seen from afar, 1 close on the front. */
    float close;
    /** As in {@link Hub#park}. */
    float[][] park = {};

    /** Where a point stands on the screen. */
    float[] spot(float x, float y, float z) { at(x, y, z); return q; }

    /** Height of the scanning beam in feet, or below zero between sweeps. */
    static float beam(float t) {
        float u = t % 14 / 5;
        return u > 1 ? -9 : 37 * (.5f - .5f * (float) Math.cos(u * 2 * Math.PI)) - .5f;
    }

    /** A line of light where a level sheet at height h cuts the walls and roofs. */
    void scan(Canvas g, float h, float alpha) {
        if (!ready || h < 0) return;
        int n = 0;
        for (Face f : faces) {
            int k = 0, m = f.p.length;
            for (int i = 0; i < m && k < cut.length; i += 3) {
                int j = (i + 3) % m;
                float a = f.p[i + 1] - h, b = f.p[j + 1] - h;
                if (a < 0 == b < 0) continue;
                float u = a / (a - b);
                cut[k][0] = f.p[i] + (f.p[j] - f.p[i]) * u;
                cut[k++][1] = f.p[i + 2] + (f.p[j + 2] - f.p[i + 2]) * u;
            }
            java.util.Arrays.sort(cut, 0, k, (a, b) -> Float.compare(a[0] + a[1] * 1.01f, b[0] + b[1] * 1.01f));
            for (int i = 0; i + 1 < k && n + 4 <= buf.length; i += 2) {
                at(cut[i][0], h, cut[i][1]); buf[n++] = q[0]; buf[n++] = q[1];
                at(cut[i + 1][0], h, cut[i + 1][1]); buf[n++] = q[0]; buf[n++] = q[1];
            }
        }
        ink(0x3035D6FF, 16, alpha); g.drawLines(buf, 0, n, line);
        ink(0x7035D6FF, 7, alpha); g.drawLines(buf, 0, n, line);
        ink(0xFFE4FBFF, 2.5f, alpha); g.drawLines(buf, 0, n, line);
    }

    private final float[][] cut = new float[16][2];

    void draw(Canvas g, float t, float alpha) {
        if (!ready) return;
        ring(g, 56, 4, t * .3f, 3, .85f * alpha);
        ring(g, 52, 48, -t * .12f, 5, .45f * alpha);
        ring(g, 48, 3, -t * .35f, 2, .85f * alpha);
        int n = 0;
        for (float[] l : lot) n = seg(l, 0, n);
        ink(0x8035D6FF, 1.5f, alpha);
        g.drawLines(buf, 0, n, line);
        paint(g, faces, alpha);
    }

    /** Centre x, base y, scale, cos and sin of the turn and of the tilt, middle in depth and across: as last aimed. */
    float[] view() {
        view[0] = cx; view[1] = by; view[2] = s; view[3] = ca; view[4] = sa; view[5] = ct; view[6] = st; view[7] = mid; view[8] = midX; view[10] = open;
        return view;
    }

    /** Every wall and roof as triangles, or null before the model is read. */
    float[] walls() {
        if (!ready) return null;
        List<Face> all;
        synchronized (faces) { all = new ArrayList<>(faces); }
        int n = 0;
        for (Face f : all) n += f.tri.length;
        float[] o = new float[3 * n];
        n = 0;
        for (Face f : all) for (short i : f.tri) for (int a = 0; a < 3; a++) o[n++] = f.p[3 * i + a];
        return o;
    }

    /** Fills the points in xy. The TV ignores the paint's own colour here, so every corner carries it. */
    private void solid(Canvas g, int points, short[] tri, int colour) {
        java.util.Arrays.fill(flat, 0, 2 * points, colour);
        fill.setColor(0xFFFFFFFF);
        g.drawVertices(Canvas.VertexMode.TRIANGLES, 2 * points, xy, 0, null, 0, flat, 0, tri, 0, tri.length, fill);
    }

    private void paint(Canvas g, List<Face> faces, float alpha) {
        for (Face f : faces) {
            float d = 0;
            for (int i = 0; i < f.p.length; i += 3) { at(f.p[i], f.p[i + 1], f.p[i + 2]); d += q[2]; }
            f.depth = d / (f.p.length / 3);
        }
        synchronized (faces) {
            for (int i = 1; i < faces.size(); i++) {
                Face f = faces.get(i);
                int j = i - 1;
                for (; j >= 0 && faces.get(j).depth > f.depth; j--) faces.set(j + 1, faces.get(j));
                faces.set(j + 1, f);
            }
        }
        for (int i = 0; i < faces.size(); i++) {
            face(g, faces.get(i), alpha);
        }
    }

    private Face front;

    private void quad(Canvas g, float[] v, int colour) {
        for (int i = 0; i < 4; i++) {
            at(v[3 * i], v[3 * i + 1], v[3 * i + 2]);
            xy[2 * i] = q[0]; xy[2 * i + 1] = q[1];
        }
        solid(g, 4, QUAD, colour);
    }

    /** The garage door, as far down as it is. */
    private void shut(Canvas g, float alpha) {
        float low = 7 * open;
        quad(g, new float[] {10.8f, low, .05f, 26.8f, low, .05f, 26.8f, 7, .05f, 10.8f, 7, .05f}, Math.round(70 * alpha) << 24 | 0x07364C);
        int n = 0;
        for (int i = 0; i < 5; i++) {
            float y = low + (7 - low) * i / 4;
            n = seg(new float[] {10.8f, y, .08f, 26.8f, y, .08f}, 0, n);
        }
        for (int i = 0; i <= 8; i++) n = seg(new float[] {10.8f + 2 * i, low, .08f, 10.8f + 2 * i, 7, .08f}, 0, n);
        ink(0xF2FFB347, 1.8f, alpha);
        g.drawLines(buf, 0, n, line);
    }

    /** Lets every light that is on light one window. */
    void light(long lights) {
        long w = 0;
        for (int i = 0; i < 60 && windows > 0; i++) if ((lights >> i & 1) == 1) w |= 1L << i * 5 % windows;
        lit = w;
    }

    private void face(Canvas g, Face f, float alpha) {
        int c = f.p.length / 3;
        for (int i = 0; i < c; i++) {
            at(f.p[3 * i], f.p[3 * i + 1], f.p[3 * i + 2]);
            xy[2 * i] = q[0];
            xy[2 * i + 1] = q[1];
            int e = 4 * ((i + c - 1) % c);
            rim[4 * i] = rim[e + 2] = q[0];
            rim[4 * i + 1] = rim[e + 3] = q[1];
        }
        float side = Math.abs(f.nz * ca - f.nx * sa), l = f.roof ? .5f + .5f * Math.abs(f.ny) : .25f + .6f * side;
        int a = Math.round(230 * alpha);
        int tone = f.roof ? Color.argb(a, (int) (10 + 18 * l), (int) (70 + 70 * l), (int) (105 + 85 * l))
                : Color.argb(a, (int) (3 + 8 * l), (int) (26 + 52 * l), (int) (44 + 72 * l));
        solid(g, c, f.tri, tone);
        for (int i = 0; i < f.windows.size(); i++) {
            if ((lit >> f.number.get(i) & 1) == 0) continue;
            quad(g, f.windows.get(i), Math.round(200 * alpha) << 24 | 0xFFC46B);
        }
        for (int k = 3; k >= 0; k--) {
            float[] v = f.lines[k];
            if (v.length == 0) continue;
            int n = 0;
            for (int i = 0; i < v.length && n + 4 <= buf.length; i += 6) n = seg(v, i, n);
            ink(INK[k], WIDTH[k], alpha);
            g.drawLines(buf, 0, n, line);
        }
        if (f == front && open < .98f) shut(g, alpha);
        ink(0x2935D6FF, 7, alpha);
        g.drawLines(rim, 0, 4 * c, line);
        ink(0xF235D6FF, 2, alpha * (.55f + .45f * f.k));
        g.drawLines(rim, 0, 4 * c, line);
    }

    private int seg(float[] v, int i, int n) {
        at(v[i], v[i + 1], v[i + 2]);
        buf[n] = q[0]; buf[n + 1] = q[1];
        at(v[i + 3], v[i + 4], v[i + 5]);
        buf[n + 2] = q[0]; buf[n + 3] = q[1];
        return n + 4;
    }

    private void ink(int c, float w, float alpha) {
        line.setColor(Math.round((c >>> 24) * alpha) << 24 | c & 0xFFFFFF);
        line.setStrokeWidth(w);
    }

    private void ring(Canvas g, float r, int parts, float turn, float w, float alpha) {
        int n = 0, steps = parts > 9 ? 1 : 14;
        for (int i = 0; i < parts; i++) for (int j = 0; j < steps; j++) {
            for (int e = 0; e < 2; e++) {
                double a = turn + (i + .6 * (j + e) / steps) * 2 * Math.PI / parts;
                at(14.4f + r * (float) Math.cos(a), -3, -MID + r * (float) Math.sin(a));
                buf[n++] = q[0]; buf[n++] = q[1];
            }
        }
        ink(0xFF35D6FF, w, alpha);
        g.drawLines(buf, 0, n, line);
    }
}
