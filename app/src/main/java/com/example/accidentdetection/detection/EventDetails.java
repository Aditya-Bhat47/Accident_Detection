package com.example.accidentdetection.detection;

/**
 * Everything worth remembering about one alert, stored as one text value in the History table.
 * Plain Java (no Android classes) so it can be tested on a PC.
 */
public final class EventDetails {

    private static final String VERSION = "v1";
    private static final String SEP = "\t";
    private static final int FIELDS = 14;

    public final boolean hasSensors;        // false for a manual SOS
    public final String severityLabel;      // SEVERE, NOT ASSESSED, ...
    public final int severityIndex;
    public final String factors;
    public final int confidence;
    public final float peakG, speedBeforeKmh, spinRadPerSec, tiltDeg, soundDbAbove;
    public final boolean noResponse;
    public final int contactsReached;
    public final boolean servicesTexted;

    public EventDetails(boolean hasSensors, String severityLabel, int severityIndex, String factors,
                        int confidence, float peakG, float speedBeforeKmh, float spinRadPerSec,
                        float tiltDeg, float soundDbAbove, boolean noResponse,
                        int contactsReached, boolean servicesTexted) {
        this.hasSensors = hasSensors;
        this.severityLabel = severityLabel == null ? "" : severityLabel;
        this.severityIndex = severityIndex;
        this.factors = factors == null ? "" : factors;
        this.confidence = confidence;
        this.peakG = peakG;
        this.speedBeforeKmh = speedBeforeKmh;
        this.spinRadPerSec = spinRadPerSec;
        this.tiltDeg = tiltDeg;
        this.soundDbAbove = soundDbAbove;
        this.noResponse = noResponse;
        this.contactsReached = contactsReached;
        this.servicesTexted = servicesTexted;
    }

    public static EventDetails from(AccidentDetails d, SeverityAssessor.Severity severity,
                                    boolean noResponse, int contactsReached, boolean servicesTexted) {
        if (d == null) {
            return new EventDetails(false, severity.label(), severity.index, severity.factors,
                    0, 0f, 0f, 0f, 0f, 0f, noResponse, contactsReached, servicesTexted);
        }
        return new EventDetails(true, severity.label(), severity.index, severity.factors,
                d.confidence, d.peakG, d.speedBeforeKmh, d.peakAngularRadPerSec, d.tiltDeg,
                d.soundDbAbove, noResponse, contactsReached, servicesTexted);
    }

    public String encode() {
        return VERSION + SEP + (hasSensors ? 1 : 0) + SEP + clean(severityLabel) + SEP + severityIndex
                + SEP + clean(factors) + SEP + confidence + SEP + peakG + SEP + speedBeforeKmh
                + SEP + spinRadPerSec + SEP + tiltDeg + SEP + soundDbAbove + SEP + (noResponse ? 1 : 0)
                + SEP + contactsReached + SEP + (servicesTexted ? 1 : 0);
    }

    /** @return null for empty or unreadable text (older history rows have none) */
    public static EventDetails decode(String text) {
        if (text == null || text.isEmpty()) return null;
        String[] p = text.split(SEP, -1);
        if (p.length != FIELDS || !VERSION.equals(p[0])) return null;
        try {
            return new EventDetails(
                    "1".equals(p[1]), p[2], Integer.parseInt(p[3]), p[4], Integer.parseInt(p[5]),
                    Float.parseFloat(p[6]), Float.parseFloat(p[7]), Float.parseFloat(p[8]),
                    Float.parseFloat(p[9]), Float.parseFloat(p[10]), "1".equals(p[11]),
                    Integer.parseInt(p[12]), "1".equals(p[13]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String clean(String s) {
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }
}
