package tv.jarvis.home;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;

/** An app tile, a TV input or the Settings button. */
final class Entry {
    final String id, label;
    final Intent intent;
    ActivityInfo info;
    /** Logo shape only (ALPHA_8), drawn in the theme's colours. Null means draw the label's letters. */
    Bitmap logo;
    /** Passthrough input (HDMI) opened on the Input screen. */
    boolean input, connected;
    /** What is plugged into an HDMI port, or null when this is not a port. */
    String device;

    Entry(String id, String label, Intent intent) {
        this.id = id;
        this.label = label;
        this.intent = intent;
    }
}
