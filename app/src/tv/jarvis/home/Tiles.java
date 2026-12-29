package tv.jarvis.home;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.text.TextUtils;
import android.util.DisplayMetrics;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Lists the apps and inputs, and turns each app's artwork into a single-colour logo. */
final class Tiles {
    static final String SETTINGS = "settings";
    private static final String LIVE_TV = "com.amazon.tv.livetv";
    /** First on screen, in this order; any other TV app follows by name. */
    private static final List<String> ORDER = Arrays.asList(
            "com.amazon.firetv.youtube", "com.netflix.ninja", "com.amazon.firebat", "com.disney.disneyplus",
            "com.apple.atve.amazon.appletv", "com.spotify.tv.android", "com.peacock.peacockfiretv", "com.cbs.ott",
            "net.comeandsee.thechosen", "tv.pluto.android", "com.apple.airplay.amazon.airplay");
    private static final Set<String> HIDDEN = new HashSet<>(Arrays.asList(
            "com.mediatek.opapp", "com.amazon.tv.earlyaccess", "io.github.abhishekkaisar.glassos",
            "tv.dumbtv.home", "com.amazon.tv.launcher", "com.amazon.venezia"));
    /** Apps whose banner is a photo rather than a logo: use the icon. */
    private static final Set<String> USE_ICON = new HashSet<>();

    private Tiles() {}

    /** Made-up apps, for pictures of the screen. */
    private static List<Entry> sample(String... names) {
        List<Entry> out = new ArrayList<>();
        for (String n : names) out.add(new Entry("sample." + n, n, new Intent()));
        return out;
    }

    static List<Entry> apps(Context c) {
        if (Config.get(c).demo) return sample("Movies", "Shows", "Music", "Photos", "News", "Sports", "Games", "Kids", "Cooking", "Travel", "Fitness", "Radio");
        PackageManager pm = c.getPackageManager();
        Map<String, Entry> found = new LinkedHashMap<>();
        collect(pm, found, Intent.CATEGORY_LEANBACK_LAUNCHER, true, c.getPackageName());
        collect(pm, found, Intent.CATEGORY_LAUNCHER, false, c.getPackageName());
        List<Entry> out = new ArrayList<>(found.values());
        Collections.sort(out, (a, b) -> {
            int x = rank(a.id), y = rank(b.id);
            return x != y ? Integer.compare(x, y) : a.label.compareToIgnoreCase(b.label);
        });
        for (Entry e : out) e.logo = logo(c, e.info);
        return out;
    }

    private static int rank(String id) {
        int i = ORDER.indexOf(id);
        return i < 0 ? ORDER.size() : i;
    }

    private static void collect(PackageManager pm, Map<String, Entry> found, String category, boolean tv, String self) {
        for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(category), 0)) {
            ActivityInfo ai = ri.activityInfo;
            String p = ai.packageName;
            if (p.equals(self) || HIDDEN.contains(p) || found.containsKey(p)) continue;
            // Phone-style entries are mostly Amazon's own tools; only the known ones are wanted.
            if (!tv && !ORDER.contains(p)) continue;
            Entry e = new Entry(p, name(p, ri.loadLabel(pm).toString()), new Intent(Intent.ACTION_MAIN)
                    .addCategory(category).setClassName(p, ai.name));
            e.info = ai;
            found.put(p, e);
        }
    }

    private static String name(String pkg, String label) {
        if ("com.cbs.ott".equals(pkg)) return "Paramount+";
        if ("com.amazon.firebat".equals(pkg)) return "Prime Video";
        return label.trim();
    }

    /** HDMI ports in order, Live TV when there is a tuner, then Settings. */
    static List<Entry> chips(Context c, TvInputManager tv) {
        List<Entry> out = new ArrayList<>();
        if (Config.get(c).demo) {
            out = sample("HDMI 1", "HDMI 2", "HDMI 3");
            for (Entry e : out) e.connected = !e.label.equals("HDMI 3");
            for (Entry e : out) e.device = e.connected ? "Connected" : "Empty";
            out.add(new Entry(SETTINGS, "Settings", new Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.LEANBACK_SETTINGS")));
            return out;
        }
        boolean tuner = false;
        if (tv != null) {
            for (TvInputInfo in : tv.getTvInputList()) {
                if (in.getType() == TvInputInfo.TYPE_TUNER && in.getId().matches(".*/HW\\d+")) tuner = true;
                if (!in.isPassthroughInput() || in.getType() != TvInputInfo.TYPE_HDMI || in.isHidden(c)
                        || in.getParentId() != null) continue;
                CharSequence label = in.loadCustomLabel(c);
                if (TextUtils.isEmpty(label)) label = in.loadLabel(c);
                Entry e = new Entry(in.getId(), label.toString(), null);
                e.input = true;
                e.connected = tv.getInputState(in.getId()) == TvInputManager.INPUT_STATE_CONNECTED;
                e.device = e.connected ? "Connected" : "Empty";
                out.add(e);
            }
            Collections.sort(out, (a, b) -> a.label.compareToIgnoreCase(b.label));
        }
        // A channel that does not exist opens Live TV on the last channel, or its channel scan.
        Intent live = new Intent(Intent.ACTION_VIEW).setDataAndType(TvContract.buildChannelUri(Integer.MAX_VALUE),
                "vnd.android.cursor.item/channel").setPackage(LIVE_TV);
        if (tuner && c.getPackageManager().resolveActivity(live, 0) != null) out.add(new Entry(LIVE_TV, "Live TV", live));
        out.add(new Entry(SETTINGS, "Settings", new Intent(Intent.ACTION_MAIN)
                .addCategory("android.intent.category.LEANBACK_SETTINGS")));
        return out;
    }

    /** How much of the banner's artwork, from the top, is the logo: the rest is a slogan or a smudge. */
    private static float cut(String pkg) {
        return "tv.pluto.android".equals(pkg) ? .84f : "com.disney.disneyplus".equals(pkg) ? .86f : 1;
    }

    private static Bitmap logo(Context c, ActivityInfo ai) {
        PackageManager pm = c.getPackageManager();
        try {
            Drawable banner = USE_ICON.contains(ai.packageName) ? null : ai.loadBanner(pm);
            if (banner != null) {
                Bitmap b = shape(banner, 480, 270, "com.disney.disneyplus".equals(ai.packageName) ? .5f : .22f, cut(ai.packageName));
                if (b != null) return b;
            }
            Drawable icon = null;
            if (ai.getIconResource() != 0) {
                Resources r = pm.getResourcesForApplication(ai.applicationInfo);
                icon = r.getDrawableForDensity(ai.getIconResource(), DisplayMetrics.DENSITY_XXXHIGH, null);
            }
            return shape(icon != null ? icon : ai.loadIcon(pm), 256, 256, .22f, 1);
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return null;
        }
    }

    /**
     * The part of the picture that differs from its background, as an alpha mask cropped to size.
     * The background is the median colour along the border; null when nothing stands out.
     */
    private static Bitmap shape(Drawable d, int w, int h, float floor, float keep) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, w, h);
        d.draw(new Canvas(b));
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        b.recycle();
        int mx = w / 60, my = h / 40, n = 0;
        int[][] edge = new int[3][2 * (w + h)];
        for (int x = mx; x < w - mx; x++) for (int y : new int[] {my, h - 1 - my}) n = sample(px[y * w + x], edge, n);
        for (int y = my; y < h - my; y++) for (int x : new int[] {mx, w - 1 - mx}) n = sample(px[y * w + x], edge, n);
        boolean clear = n < (w + h) / 2; // mostly transparent border: the artwork's own alpha is the shape
        int br = 0, bg = 0, bb = 0;
        if (!clear) {
            for (int[] ch : edge) Arrays.sort(ch, 0, n);
            br = edge[0][n / 2]; bg = edge[1][n / 2]; bb = edge[2][n / 2];
        }
        int[] dist = new int[px.length], hist = new int[768];
        int inside = 0;
        for (int y = my; y < h - my; y++) for (int x = mx; x < w - mx; x++) {
            int p = px[y * w + x], a = Color.alpha(p);
            int v = clear ? a * 3 : (Math.abs(Color.red(p) - br) + Math.abs(Color.green(p) - bg) + Math.abs(Color.blue(p) - bb)) * a / 255;
            dist[y * w + x] = v;
            hist[Math.min(767, v)]++;
            inside++;
        }
        int top = 767;
        for (int sum = 0; top > 0; top--) { sum += hist[top]; if (sum > inside / 100) break; }
        if (top < 60) return null;
        float lo = top * floor, hi = top * (floor + .38f);
        int x0 = w, y0 = h, x1 = -1, y1 = -1;
        for (int y = my; y < h - my; y++) for (int x = mx; x < w - mx; x++) {
            float t = Math.max(0, Math.min(1, (dist[y * w + x] - lo) / (hi - lo)));
            int a = Math.round(255 * t * t * (3 - 2 * t));
            dist[y * w + x] = a << 24;
            if (a > 60) { x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y); }
        }
        if (x1 - x0 < 8 || y1 - y0 < 8) return null;
        if (keep < 1) { // drop what sits under the logo, then crop to it again
            int end = y0 + Math.round((y1 - y0) * keep);
            x0 = w; x1 = y1 = -1;
            for (int y = y0; y <= end; y++) for (int x = mx; x < w - mx; x++) {
                if (dist[y * w + x] >>> 24 > 60) { x0 = Math.min(x0, x); x1 = Math.max(x1, x); y1 = Math.max(y1, y); }
            }
            if (x1 - x0 < 8 || y1 - y0 < 8) return null;
        }
        Bitmap out = Bitmap.createBitmap(dist, y0 * w + x0, w, x1 - x0 + 1, y1 - y0 + 1, Bitmap.Config.ARGB_8888);
        Bitmap mask = out.extractAlpha();
        out.recycle();
        return mask;
    }

    private static int sample(int p, int[][] edge, int n) {
        if (Color.alpha(p) < 200 || n >= edge[0].length) return n;
        edge[0][n] = Color.red(p); edge[1][n] = Color.green(p); edge[2][n] = Color.blue(p);
        return n + 1;
    }
}
