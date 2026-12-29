package tv.jarvis.home;

import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

/**
 * Turns the soundbar on with the TV. When it sleeps it ignores the TV's usual polling, but it does
 * answer the handshake the TV makes when HDMI control is switched on, so that setting is switched
 * off and on again. This needs WRITE_SECURE_SETTINGS, granted once over adb. The TV itself turns
 * the soundbar off.
 *
 * Many soundbars also switch themselves off after ten silent minutes. While the TV is on and nothing is
 * playing, a deep tone, too low for the soundbar to sound much of, keeps it awake: 12 seconds every
 * two minutes. (A fainter one, 45 Hz at .006 for 4 seconds, played but did not hold it on.) If it
 * drops off all the same while the TV is on, it is woken again.
 */
final class Soundbar {
    private static final long EVERY_MS = 2 * 60_000L;
    private static final int RATE = 48000, SECONDS = 12;
    private static final double HZ = 32, LEVEL = .07;

    private static final String CEC = "hdmi_control_enabled";
    private static final int TRIES = 3;
    /** At most one rescue in this time, so that a soundbar unplugged on purpose is left alone. */
    private static final long LOST_MS = 3 * 60_000L;

    private final Context c;
    private final AudioManager am;
    private final Runnable wake = this::wake, on = this::controlOn;
    private int tries, checks;
    private boolean awake, offNow;
    private long lostAt = -LOST_MS;
    private final AudioDeviceCallback lost = new AudioDeviceCallback() {
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] gone) {
            if (!awake || ready() || checks > 0 || SystemClock.elapsedRealtime() - lostAt < LOST_MS) return;
            Log.i("jarvis", "soundbar dropped off");
            lostAt = SystemClock.elapsedRealtime();
            tries = 0;
            ui.removeCallbacks(wake);
            ui.postDelayed(wake, 4000);
        }
    };
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable beat = this::beat, end = this::end;
    private AudioTrack track;

    Soundbar(Context c) {
        this.c = c;
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        am.registerAudioDeviceCallback(lost, ui);
        // In case the app was stopped halfway through a wake-up.
        if (allowed() && Settings.Global.getInt(c.getContentResolver(), CEC, 1) == 0) controlOn();
    }

    private boolean allowed() {
        return c.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
    }

    /** Whether the TV's sound is going to the soundbar. */
    boolean ready() {
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (d.getType() == AudioDeviceInfo.TYPE_HDMI_ARC || d.getType() == 29 /* eARC, from Android 12 */) return true;
        }
        return false;
    }

    /** The TV came on. Its own handshake gets a moment first. */
    void woke() {
        start();
        tries = 0;
        checks = 0;
        ui.removeCallbacks(wake);
        ui.postDelayed(wake, 1200);
    }

    private void wake() {
        if (ready()) { Log.i("jarvis", "soundbar on"); return; }
        if (checks > 0) { checks--; ui.postDelayed(wake, 1000); return; }
        if (tries++ >= TRIES || !allowed()) { Log.i("jarvis", "soundbar did not answer"); return; }
        Log.i("jarvis", "waking the soundbar");
        offNow = true;
        Settings.Global.putInt(c.getContentResolver(), CEC, 0);
        checks = 8;
        ui.postDelayed(on, 1200);
        ui.postDelayed(wake, 2200);
    }

    private void controlOn() {
        ui.removeCallbacks(on);
        offNow = false;
        Settings.Global.putInt(c.getContentResolver(), CEC, 1);
    }

    void start() {
        awake = true;
        ui.removeCallbacks(beat);
        ui.postDelayed(beat, EVERY_MS);
    }

    void close() {
        stop();
        am.unregisterAudioDeviceCallback(lost);
    }

    void stop() {
        awake = false;
        ui.removeCallbacks(beat);
        ui.removeCallbacks(wake);
        if (offNow) controlOn();
        end();
    }

    private void beat() {
        start();
        // An app that is playing keeps the soundbar awake by itself, and must not be disturbed.
        if (!am.getActivePlaybackConfigurations().isEmpty() || am.isMusicActive()) return;
        end();
        short[] pcm = new short[RATE * SECONDS];
        for (int i = 0; i < pcm.length; i++) {
            double fade = Math.min(1, Math.min(i, pcm.length - 1 - i) / (RATE * 1.5));
            pcm[i] = (short) Math.round(32767 * LEVEL * fade * Math.sin(2 * Math.PI * HZ * i / RATE));
        }
        try {
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.length * 2).build();
            track.write(pcm, 0, pcm.length);
            track.play();
            ui.postDelayed(end, SECONDS * 1000L + 500);
            Log.i("jarvis", "soundbar kept awake");
        } catch (RuntimeException e) {
            Log.w("jarvis", "could not keep the soundbar awake", e);
            end();
        }
    }

    private void end() {
        ui.removeCallbacks(end);
        if (track != null) track.release();
        track = null;
    }
}
