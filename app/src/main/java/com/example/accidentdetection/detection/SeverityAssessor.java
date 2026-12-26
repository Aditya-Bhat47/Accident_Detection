package com.example.accidentdetection.detection;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Estimates HOW BAD an accident may be, from what the phone measured.
 *
 * This is different from the detector's score: the score says "this is probably an
 * accident", the severity says "it may be a serious one". It is an ESTIMATE from phone
 * sensors, not a medical assessment, and every message says so.
 *
 *   impact size ........ 0-40  (3 g = 0, 8 g or more = 40; many phone sensors stop at about 8 g)
 *   speed before ....... 0-30  (15 km/h = 0, 60 km/h or more = 30)
 *   rolled / tumbled ... 0-15  (gyroscope spin and how far the phone ended up tilted)
 *   crash sound ........ 0-8   (how much louder than the background)
 *   no response ........ +15   (the countdown ran out and nobody answered)
 */
public final class SeverityAssessor {

    private SeverityAssessor() { }

    public enum Level { UNKNOWN, MINOR, MODERATE, SEVERE, CRITICAL }

    /** Police and hospital numbers are only texted from this level up. */
    public static final int SERVICES_MIN_INDEX = 55;

    public static final class Severity {
        public final Level level;
        public final int index;           // 0-100
        public final String factors;      // plain-English reasons

        Severity(Level level, int index, String factors) {
            this.level = level;
            this.index = index;
            this.factors = factors;
        }

        public String label() {
            return level == Level.UNKNOWN ? "NOT ASSESSED" : level.name();
        }

        /** "SEVERE (64/100)" */
        public String shortText() {
            return level == Level.UNKNOWN ? label() : label() + " (" + index + "/100)";
        }

        public boolean alertsServices() {
            return level != Level.UNKNOWN && index >= SERVICES_MIN_INDEX;
        }
    }

    public static Severity unknown() {
        return new Severity(Level.UNKNOWN, 0, "manual alert, severity not assessed");
    }

    /**
     * @param noResponse true when the countdown ran out without the user answering
     */
    public static Severity assess(AccidentDetails d, boolean noResponse) {
        if (d == null) return unknown();

        List<String> why = new ArrayList<>();

        float impact = clamp((d.peakG - 3f) / (8f - 3f)) * 40f;
        why.add(String.format(Locale.US, "impact %.1fg", d.peakG));

        float speed = clamp((d.speedBeforeKmh - 15f) / (60f - 15f)) * 30f;
        if (d.speedBeforeKmh >= 20f) {
            why.add(String.format(Locale.US, "about %.0f km/h before", d.speedBeforeKmh));
        }

        int rotation = 0;
        if (d.peakAngularRadPerSec >= 6f) rotation = 12;
        else if (d.peakAngularRadPerSec >= 3f) rotation = 8;
        if (d.tiltDeg >= 90f) rotation += 3;
        else if (d.tiltDeg >= 45f && rotation == 0) rotation = 5;
        rotation = Math.min(rotation, 15);
        if (rotation >= 8) why.add("rolled or tumbled");
        else if (rotation > 0) why.add("phone ended tilted");

        int sound = 0;
        if (d.soundDbAbove >= 25f) sound = 8;
        else if (d.soundDbAbove >= 20f) sound = 6;
        else if (d.soundDbAbove >= 12f) sound = 3;
        if (sound >= 6) why.add("loud crash sound");
        else if (sound > 0) why.add("noticeable bang");

        float total = impact + speed + rotation + sound;
        if (noResponse) {
            total += 15f;
            why.add("no response to the alert");
        }

        int index = Math.max(0, Math.min(100, Math.round(total)));
        return new Severity(levelFor(index), index, join(why));
    }

    public static Level levelFor(int index) {
        if (index >= 75) return Level.CRITICAL;
        if (index >= SERVICES_MIN_INDEX) return Level.SEVERE;
        if (index >= 30) return Level.MODERATE;
        return Level.MINOR;
    }

    private static float clamp(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static String join(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(parts.get(i));
        }
        return sb.toString();
    }
}
