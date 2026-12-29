package tv.jarvis.home;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.util.Base64;
import android.util.Log;
import android.widget.TextView;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Takes the choices made in setup.html: "am start -n .../tv.jarvis.home.Setup --es c BASE64URL". The manifest lets only
 * holders of DUMP, such as the adb shell, start it. It runs in a process of its own, stores the choices, ends the
 * app's other process so that it starts afresh, sets the few system settings that were asked for, and opens the home
 * screen. "--ez undo true" puts those settings back as they were found.
 */
public final class Setup extends Activity {
    private static final String[] SPEED = {"window_animation_scale", "transition_animation_scale", "animator_duration_scale"};
    private static final String SERVICES = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, ALARMS = "alarm_manager_constants";
    private final StringBuilder said = new StringBuilder();
    private SharedPreferences was;
    private boolean may;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        was = getSharedPreferences("before", Context.MODE_PRIVATE);
        may = checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
        TextView v = new TextView(this);
        v.setTextColor(0xFFD6F8FF);
        v.setTextSize(24);
        v.setPadding(120, 100, 120, 60);
        setContentView(v);
        boolean undo = getIntent().getBooleanExtra("undo", false);
        try { if (undo) undo(); else store(getIntent().getStringExtra("c")); }
        catch (IllegalArgumentException | JSONException e) {
            said.append("The settings could not be read. Copy the whole command from the setup page and run it again.\n");
            v.setText(said);
            Log.w("jarvis", "setup: " + e.getClass().getSimpleName());
            return;
        }
        v.setText(said);
        for (String s : said.toString().split("\n")) Log.i("jarvis", "setup: " + s);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (!undo) startActivity(new Intent(this, Home.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
        }, undo ? 6000 : 3500);
    }

    private void store(String text) throws JSONException {
        if (text == null || text.length() > 60_000) throw new IllegalArgumentException();
        JSONObject j = new JSONObject(new String(Base64.decode(text, Base64.URL_SAFE), java.nio.charset.StandardCharsets.UTF_8));
        getSharedPreferences(Config.FILE, Context.MODE_PRIVATE).edit().putString("json", j.toString()).commit();
        restart();
        said.append("Your choices are saved.\n");
        if (!may) {
            said.append("The permission step was skipped, so the HOME button still opens the TV's own home screen.\n");
            return;
        }
        JSONObject f = j.optJSONObject("f");
        boolean guard = f != null && f.optBoolean("homebutton");
        guard(guard);
        said.append(guard ? "The HOME button opens Jarvis.\n" : "The HOME button is unchanged.\n");
        if (f != null && f.optBoolean("quick")) {
            for (String k : SPEED) { keep(k, Settings.Global.getString(getContentResolver(), k)); Settings.Global.putString(getContentResolver(), k, "0.5"); }
            said.append("Menu animations are twice as fast.\n");
        } else for (String k : SPEED) back(k);
    }

    private void undo() {
        said.append("Undoing the setup.\n");
        if (!may) { said.append("Nothing was changed.\n"); return; }
        guard(false);
        for (String k : SPEED) back(k);
        restart();
        said.append("The HOME button and animations are back to how they were. You can now uninstall the app.\n");
    }

    /** Remembers what a setting was before the first change to it. */
    private void keep(String key, String value) {
        if (!was.contains(key)) was.edit().putString(key, value == null ? "" : value).commit();
    }

    private void back(String key) {
        if (!was.contains(key)) return;
        String v = was.getString(key, "");
        Settings.Global.putString(getContentResolver(), key, v.isEmpty() ? null : v);
        was.edit().remove(key).commit();
    }

    /** Adds {@link Guard} to the accessibility services that are on, or takes it out; the others stay. */
    private void guard(boolean on) {
        String me = getPackageName() + "/" + Guard.class.getName(), now = Settings.Secure.getString(getContentResolver(), SERVICES);
        StringBuilder o = new StringBuilder();
        if (now != null) for (String s : now.split(":")) if (s.contains("/") && !s.equals(me)) o.append(o.length() > 0 ? ":" : "").append(s);
        String others = o.toString();
        // Off first: Android starts a service only when the list changes.
        Settings.Secure.putString(getContentResolver(), SERVICES, others);
        if (on) {
            Settings.Secure.putString(getContentResolver(), SERVICES, others.isEmpty() ? me : others + ":" + me);
            Settings.Secure.putInt(getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            String c = Settings.Global.getString(getContentResolver(), ALARMS);
            if (c == null || !c.contains("min_futurity=0")) { // lets Guard's launch go out at once
                keep(ALARMS, c);
                Settings.Global.putString(getContentResolver(), ALARMS, c == null || c.isEmpty() ? "min_futurity=0" : c + ",min_futurity=0");
            }
        } else {
            if (others.isEmpty()) Settings.Secure.putInt(getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 0);
            back(ALARMS);
        }
    }

    private void restart() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        java.util.List<ActivityManager.RunningAppProcessInfo> all = am.getRunningAppProcesses();
        if (all != null) for (ActivityManager.RunningAppProcessInfo p : all) {
            if (p.uid == Process.myUid() && p.pid != Process.myPid() && p.processName.equals(getPackageName())) Process.killProcess(p.pid);
        }
    }
}
