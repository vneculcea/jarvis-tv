package tv.jarvis.home;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import org.json.JSONObject;

/**
 * Looks at the driveway through a camera in Home Assistant. Some, like Ring, give only live video, so the TV
 * opens it for a few seconds behind the home screen in a web view, which is thrown away after. See res/raw/eye.html.
 */
final class Eye {
    interface Seen { void cars(JSONObject where); }

    private static final long LIMIT_MS = 60_000;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable late = () -> { Log.w("jarvis", "driveway: took too long"); close(); };
    private Runnable again = () -> { };
    private WebView web;

    /** On the UI thread. */
    void look(ViewGroup stage, String home, String token, Config k, Seen seen) {
        org.json.JSONArray cars = new org.json.JSONArray();
        for (Config.Car c : k.cars()) cars.put(c.look.isEmpty() ? (c.year + " " + c.name).trim() : c.look);
        open(stage, home, token, seen, "look(" + JSONObject.quote(token) + "," + JSONObject.quote(k.id("camera")) + "," + JSONObject.quote(k.id("ai")) + "," + cars + "," + k.list("crop") + ")", 320, 180, 2);
    }

    private void open(ViewGroup stage, String home, String token, Seen seen, String run, int width, int height, int left) {
        if (web != null) return;
        String page;
        try (InputStream in = stage.getContext().getResources().openRawResource(R.raw.eye)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            page = o.toString("UTF-8");
            web = new WebView(stage.getContext());
        } catch (Exception e) {
            Log.w("jarvis", "driveway: " + e);
            return;
        }
        WebView w = web;
        w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        w.setFocusable(false);
        w.setFocusableInTouchMode(false);
        w.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        w.getSettings().setJavaScriptEnabled(true);
        w.getSettings().setMediaPlaybackRequiresUserGesture(false);
        w.getSettings().setAllowFileAccess(false);
        w.getSettings().setAllowContentAccess(false);
        w.addJavascriptInterface(new Object() {
            @JavascriptInterface public void saw(String json) {
                ui.post(() -> {
                    try { seen.cars(new JSONObject(json)); } catch (org.json.JSONException e) { Log.w("jarvis", "driveway: odd answer"); }
                });
            }
            @JavascriptInterface public void failed(String why) { Log.w("jarvis", "camera: " + why); }
            @JavascriptInterface public void done() { ui.post(() -> { if (web == w) close(); }); }
        }, "tv");
        w.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }
            @Override public void onPageFinished(WebView v, String url) {
                if (web == w) w.evaluateJavascript(run, null);
            }
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                Log.w("jarvis", "driveway: web view ended");
                if (web != w) return true;
                close();
                // The TV, short of memory, may end the engine left over from last time just as it is wanted: start afresh.
                if (left > 0) {
                    again = () -> open(stage, home, token, seen, run, width, height, left - 1);
                    ui.postDelayed(again, 1200);
                }
                return true;
            }
        });
        stage.addView(w, 0, new ViewGroup.LayoutParams(width, height)); // for a look, the home screen covers it
        w.loadDataWithBaseURL(home + "/", page, "text/html", "utf-8", null);
        ui.postDelayed(late, LIMIT_MS);
    }

    void close() {
        ui.removeCallbacks(again);
        ui.removeCallbacks(late);
        WebView w = web;
        web = null;
        if (w == null) return;
        if (w.getParent() != null) ((ViewGroup) w.getParent()).removeView(w);
        w.destroy();
    }
}
