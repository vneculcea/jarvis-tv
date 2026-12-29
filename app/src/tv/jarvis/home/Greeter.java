package tv.jarvis.home;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import java.util.Calendar;

/**
 * Says a greeting when the TV wakes, in the TV's own text-to-speech voice: silent from 10 PM to 7 AM and at most once
 * every three hours.
 */
final class Greeter {
    /** After the screen comes on, so that a soundbar has time to start. */
    private static final long DELAY_MS = 3000;
    private static final long GAP_MS = 3 * 3600_000L;
    private static final int QUIET_FROM = 22, QUIET_TO = 7;
    private static final String LAST = "last_greeting";

    private final Context c;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable speak = this::speak;
    private final Soundbar soundbar;
    private final boolean on;
    private TextToSpeech voice;
    private int waited;
    /** For a test from adb: the next wake greets whatever the hour. */
    private boolean armed;
    /** Loudness for that test, 0 to 1. */
    private float level = 1;
    private final BroadcastReceiver test = new BroadcastReceiver() {
        @Override public void onReceive(Context x, Intent i) {
            if (i.getBooleanExtra("house", false)) { Home.idleNow(); return; }
            if (i.hasExtra("wake_in")) { Hours.test(x, i.getIntExtra("wake_in", 2)); return; }
            if (i.hasExtra("later")) { Hud.later = i.getIntExtra("later", 0) * 60_000L; return; }
            if (i.getBooleanExtra("off", false)) { Guard.off(); return; }
            if (i.getBooleanExtra("now", false)) { greet(i.getFloatExtra("level", 1)); return; }
            armed = true;
            level = i.getFloatExtra("level", 1);
            Log.i("jarvis", "greeting armed for the next wake");
        }
    };

    Greeter(Context c, Soundbar soundbar) {
        this.c = c;
        this.soundbar = soundbar;
        on = Config.get(c).has("greeting");
        // Only holders of DUMP, such as the adb shell, may send this.
        c.registerReceiver(test, new IntentFilter("tv.jarvis.home.TEST_GREETING"), android.Manifest.permission.DUMP, null);
    }

    void woke() {
        ui.removeCallbacks(speak);
        waited = 0;
        if (android.os.SystemClock.elapsedRealtime() - Hours.wokeAt < 60_000 && !armed) return; // the clock did it, not a person
        if (due()) ui.postDelayed(speak, DELAY_MS);
    }

    void slept() {
        ui.removeCallbacks(speak);
        stop();
    }

    void close() {
        slept();
        c.unregisterReceiver(test);
    }

    private SharedPreferences prefs() {
        return c.getSharedPreferences("greeting", Context.MODE_PRIVATE);
    }

    private boolean due() {
        if (armed) return true;
        if (!on) return false;
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        long ago = System.currentTimeMillis() - prefs().getLong(LAST, 0);
        return h >= QUIET_TO && h < QUIET_FROM && (ago < 0 || ago >= GAP_MS);
    }

    private void speak() {
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        if (!pm.isInteractive()) return;
        // The soundbar takes a while to come on; after that the TV's own speakers will do.
        if (soundbar != null && !soundbar.ready() && waited++ < 40) { ui.postDelayed(speak, 1000); return; }
        if (waited > 0 && waited < 100) { waited = 100; ui.postDelayed(speak, 1500); return; }
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        // Never talk over something that is already playing.
        if (am.isMusicActive()) {
            Log.i("jarvis", "greeting skipped, something is playing");
            return;
        }
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        greet(level);
        level = 1;
        if (!armed) prefs().edit().putLong(LAST, System.currentTimeMillis()).apply();
        armed = false;
        Log.i("jarvis", "greeting started");
    }

    private void greet(float level) {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String part = h >= 5 && h < 12 ? "morning" : h >= 12 && h < 18 ? "afternoon" : "evening";
        String name = Config.get(c).name;
        say("Good " + part + (name.isEmpty() ? "" : ", " + name) + ". All systems are online.", level);
    }

    private AudioFocusRequest quieten(AudioAttributes how) {
        AudioFocusRequest f = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(how).build();
        ((AudioManager) c.getSystemService(Context.AUDIO_SERVICE)).requestAudioFocus(f);
        return f;
    }

    private static AudioAttributes speech() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    }

    private void done(AudioFocusRequest f) {
        ((AudioManager) c.getSystemService(Context.AUDIO_SERVICE)).abandonAudioFocusRequest(f);
        stop();
        Log.i("jarvis", "finished speaking");
    }

    private void say(String text, float level) {
        stop();
        TextToSpeech[] v = new TextToSpeech[1];
        v[0] = voice = new TextToSpeech(c, ok -> ui.post(() -> {
            if (voice != v[0]) return;
            if (ok != TextToSpeech.SUCCESS) { Log.w("jarvis", "this TV has no text-to-speech"); stop(); return; }
            if (voice.isLanguageAvailable(java.util.Locale.UK) >= TextToSpeech.LANG_COUNTRY_AVAILABLE) voice.setLanguage(java.util.Locale.UK);
            AudioAttributes how = speech();
            voice.setAudioAttributes(how);
            AudioFocusRequest f = quieten(how);
            voice.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) { if (id.equals("hi")) ui.post(() -> done(f)); }
                @Override public void onError(String id) { ui.post(() -> done(f)); }
            });
            android.os.Bundle b = new android.os.Bundle();
            b.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, level);
            voice.playSilentUtterance(1000, TextToSpeech.QUEUE_FLUSH, "wait"); // wakes the sound output
            voice.speak(text, TextToSpeech.QUEUE_ADD, b, "hi");
        }));
    }

    private void stop() {
        if (voice != null) voice.shutdown();
        voice = null;
    }
}
