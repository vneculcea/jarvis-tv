package tv.jarvis.home;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import java.util.Calendar;

/**
 * The stats stay up by day. From OFF to ON the TV goes off once the Jarvis screen has been left alone; at ON it
 * comes back by itself, by the TV's own clock. An app that is playing is never cut off.
 */
public final class Hours extends BroadcastReceiver {
    static final long NIGHT_IDLE_MS = 10 * 60_000L;
    /** elapsedRealtime of the last wake by the clock: no greeting for that one. */
    static volatile long wokeAt = -1_000_000;

    static boolean night(Context c) {
        Config k = Config.get(c);
        if (!k.has("hours") || k.on == k.off) return false;
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return k.off > k.on ? h >= k.off || h < k.on : h >= k.off && h < k.on;
    }

    /** Sets the next wake; a second call replaces the first. */
    static void arm(Context c) {
        if (!Config.get(c).has("hours")) return;
        Calendar at = Calendar.getInstance();
        at.set(Calendar.HOUR_OF_DAY, Config.get(c).on); at.set(Calendar.MINUTE, 0); at.set(Calendar.SECOND, 0); at.set(Calendar.MILLISECOND, 0);
        if (at.getTimeInMillis() <= System.currentTimeMillis() + 1000) at.add(Calendar.DAY_OF_YEAR, 1);
        set(c, 1, at.getTimeInMillis());
    }

    /** For a test: one more wake, in so many minutes. */
    static void test(Context c, int minutes) { set(c, 2, System.currentTimeMillis() + minutes * 60_000L); }

    private static void set(Context c, int id, long at) {
        PendingIntent p = PendingIntent.getBroadcast(c, id, new Intent(c, Hours.class).setAction("on" + id), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
        Log.i("jarvis", "hours: wake set for " + new java.util.Date(at));
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onReceive(Context c, Intent i) {
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        boolean was = pm.isInteractive();
        Log.i("jarvis", "hours: time to wake, screen was " + (was ? "on" : "off"));
        arm(c);
        if (was) return;
        wokeAt = SystemClock.elapsedRealtime();
        pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP, "jarvis:hours").acquire(15_000);
        Guard.home(c);
    }
}
