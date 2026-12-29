package tv.jarvis.home;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.tv.TvInputManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The home screen: hosts {@link Hud}, loads the tiles off the UI thread and opens what is chosen. */
public final class Home extends Activity {
    static volatile boolean inFront, stayHome;
    private static final String AIRPLAY = "com.apple.airplay.amazon.airplay";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Runnable reload = this::load;
    private Hud hud;
    private TvInputManager tv;
    private final BroadcastReceiver time = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { hud.invalidate(); }
    };
    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { reloadSoon(); }
    };
    private final TvInputManager.TvInputCallback inputs = new TvInputManager.TvInputCallback() {
        @Override public void onInputStateChanged(String id, int state) { reloadSoon(); }
        @Override public void onInputAdded(String id) { reloadSoon(); }
        @Override public void onInputRemoved(String id) { reloadSoon(); }
    };

    /** Guard saw the screen come on while this was in front. */
    static void woke() { if (hudInFront != null) hudInFront.powerUp(); }
    /** For checks from adb. */
    static void idleNow() { if (hudInFront != null) hudInFront.idleNow(); }
    private static Hud hudInFront;
    private Stats stats;
    private android.widget.FrameLayout all;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Orbit.place(Config.get(this));
        stats = Stats.get(this);
        hud = new Hud(this, this::open, stats);
        all = new android.widget.FrameLayout(this);
        all.addView(hud);
        all.addView(hud.cars);
        setContentView(all);
        hud.requestFocus();
        tv = (TvInputManager) getSystemService(Context.TV_INPUT_SERVICE);
        if (tv != null) tv.registerCallback(inputs, ui);
        IntentFilter f = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        registerReceiver(packages, f);
        load();
    }

    private void reloadSoon() {
        ui.removeCallbacks(reload);
        ui.postDelayed(reload, 700);
    }

    private void load() {
        io.execute(() -> {
            try {
                List<Entry> apps = Tiles.apps(this), chips = Tiles.chips(this, tv);
                Hud.Scene scene = Hud.render(apps, chips);
                ui.post(() -> hud.show(scene));
            } catch (RuntimeException e) {
                Log.e("jarvis", "could not load tiles", e);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        inFront = true;
        Guard.arrived(this);
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(time, f);
        hudInFront = hud;
        stats.start();
        Hub.get(this).start(all);
        hud.start(Guard.wokeAt != 0 && android.os.SystemClock.elapsedRealtime() - Guard.wokeAt < 5000);
    }

    @Override
    protected void onPause() {
        super.onPause();
        inFront = false;
        hud.stop();
        if (hudInFront == hud) {
            stats.stop();
            Hub.get(this).stop();
            hudInFront = null;
        }
        unregisterReceiver(time);
    }

    @Override public void onEnterAnimationComplete() { Guard.shown(); }

    @Override
    protected void onDestroy() {
        hud.cars.close();
        unregisterReceiver(packages);
        if (tv != null) tv.unregisterCallback(inputs);
        ui.removeCallbacksAndMessages(null);
        io.shutdownNow();
        super.onDestroy();
    }

    /** Home has nothing behind it. */
    @Override public void onBackPressed() {}

    /** Only Amazon's own apps may open the AirPlay screen; receiving works without it, so say how. */
    private void airplay() {
        String name = Settings.Global.getString(getContentResolver(), "device_name");
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("AirPlay from your iPhone")
                .setMessage("1.  Open Control Center and tap Screen Mirroring.\n\n2.  Choose "
                        + (name == null || name.isEmpty() ? "this TV" : name) + ".\n\n"
                        + "For a video or song, tap the AirPlay button in the app instead.")
                .setPositiveButton("OK", null)
                .show();
    }

    private void open(Entry e) {
        if (e.input) {
            // Same task, so BACK returns here and HOME clears it.
            startActivity(Input.open(this, e.id, e.label));
            return;
        }
        Intent i = new Intent(e.intent);
        if (AIRPLAY.equals(e.id)) {
            airplay();
            return;
        }
        if (Tiles.SETTINGS.equals(e.id) && getPackageManager().resolveActivity(i, 0) == null) {
            i = new Intent(Settings.ACTION_SETTINGS);
        }
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
                    ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle());
        } catch (RuntimeException x) {
            Log.w("jarvis", "could not open " + e.id, x);
            Toast.makeText(this, "Could not open " + e.label, Toast.LENGTH_SHORT).show();
        }
    }
}
