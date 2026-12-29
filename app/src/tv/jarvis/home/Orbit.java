package tv.jarvis.home;

/** Where the sun and moon stand, in degrees: azimuth clockwise from north, and height above the horizon. Good to about a degree. */
final class Orbit {
    private static double LAT, LON;
    /** The way the front of the house looks, square to the street: 0 north, 90 east. */
    static double FRONT = 180;

    static void place(Config c) {
        LAT = Math.toRadians(c.place ? c.lat : 40);
        LON = c.place ? c.lon : -100;
        FRONT = c.facing;
    }

    private Orbit() { }

    /** out: azimuth, height. */
    static void sun(long ms, double[] out) {
        double n = ms / 86400000.0 + 2440587.5 - 2451545, g = Math.toRadians(357.528 + .9856003 * n);
        double l = Math.toRadians(280.46 + .9856474 * n + 1.915 * Math.sin(g) + .02 * Math.sin(2 * g));
        place(n, l, 0, out);
    }

    static void moon(long ms, double[] out) {
        double n = ms / 86400000.0 + 2440587.5 - 2451545;
        double f = Math.toRadians(93.272 + 13.22935 * n);
        double l = Math.toRadians(moonWay(n));
        place(n, l, Math.toRadians(5.128 * Math.sin(f)), out);
        out[1] -= .95 * Math.cos(Math.toRadians(out[1])); // seen from the ground, not the earth's middle
    }

    /** When the sun or moon next comes over the horizon, or 0 if not within a day and a bit. */
    static long rise(long from, boolean moon) { return cross(from, moon, true); }

    /** The same for going down. */
    static long set(long from, boolean moon) { return cross(from, moon, false); }

    private static long cross(long from, boolean moon, boolean up) {
        double[] o = new double[2];
        double edge = moon ? -.1 : -.83, last = up ? 90 : -90;
        for (int i = 0; i < 26 * 60; i += 2) {
            long at = from + i * 60_000L;
            if (moon) moon(at, o); else sun(at, o);
            if (up ? last < edge && o[1] >= edge : last >= edge && o[1] < edge) return at;
            last = o[1];
        }
        return 0;
    }

    private static double moonWay(double n) {
        double m = Math.toRadians(134.963 + 13.064993 * n), d = Math.toRadians(297.85 + 12.190749 * n), g = Math.toRadians(357.528 + .9856003 * n);
        return 218.316 + 13.176396 * n + 6.289 * Math.sin(m) + 1.274 * Math.sin(2 * d - m) + .658 * Math.sin(2 * d) - .186 * Math.sin(g);
    }

    /** How far the moon is ahead of the sun, 0 to 360: 0 new, 90 first quarter, 180 full. */
    static double phase(long ms) {
        double n = ms / 86400000.0 + 2440587.5 - 2451545, g = Math.toRadians(357.528 + .9856003 * n);
        return ((moonWay(n) - (280.46 + .9856474 * n + 1.915 * Math.sin(g))) % 360 + 360) % 360;
    }

    /** The quarters are moments, so they get their name only within half a day of it. */
    static String phaseName(long ms) {
        String[] at = {"New moon", "First quarter", "Full moon", "Last quarter"};
        String[] between = {"Waxing crescent", "Waxing gibbous", "Waning gibbous", "Waning crescent"};
        double p = phase(ms);
        int near = (int) Math.round(p / 90);
        return Math.abs(p - near * 90) < 6.1 ? at[near % 4] : between[(int) (p / 90) % 4];
    }

    /** Percent of the face that is lit. */
    static int lit(long ms) { return (int) Math.round(50 * (1 - Math.cos(Math.toRadians(phase(ms))))); }

    /** Miles from the middle of the earth, good to a few hundred. */
    static double miles(long ms) {
        double n = ms / 86400000.0 + 2440587.5 - 2451545;
        double m = Math.toRadians(134.963 + 13.064993 * n), d = Math.toRadians(297.85 + 12.190749 * n);
        return (385001 - 20905 * Math.cos(m) - 3699 * Math.cos(2 * d - m) - 2956 * Math.cos(2 * d) - 570 * Math.cos(2 * m)) / 1.609344;
    }

    static long nextFull(long from) {
        double last = 360;
        for (int i = 0; i < 31 * 48; i++) {
            long at = from + i * 1800_000L;
            double p = phase(at);
            if (last < 180 && p >= 180) return at;
            last = p;
        }
        return 0;
    }

    private static void place(double n, double l, double b, double[] out) {
        double e = Math.toRadians(23.439 - 4e-7 * n);
        double ra = Math.atan2(Math.sin(l) * Math.cos(e) - Math.tan(b) * Math.sin(e), Math.cos(l));
        double de = Math.asin(Math.sin(b) * Math.cos(e) + Math.cos(b) * Math.sin(e) * Math.sin(l));
        double h = Math.toRadians((280.46062 + 360.98564737 * n + LON) % 360) - ra;
        out[1] = Math.toDegrees(Math.asin(Math.sin(LAT) * Math.sin(de) + Math.cos(LAT) * Math.cos(de) * Math.cos(h)));
        out[0] = (Math.toDegrees(Math.atan2(-Math.sin(h), Math.tan(de) * Math.cos(LAT) - Math.sin(LAT) * Math.cos(h))) + 360) % 360;
    }
}
