package com.example.accidentdetection.detection;

/** What the sensors measured during one detected accident. Plain data, no Android classes. */
public final class AccidentDetails {

    public final float peakG;
    public final float speedBeforeKmh;
    public final float peakAngularRadPerSec;
    public final float tiltDeg;
    public final float soundDbAbove;
    public final int confidence;          // the detector's 0-100 score: "is this an accident?"

    public AccidentDetails(float peakG, float speedBeforeKmh, float peakAngularRadPerSec,
                           float tiltDeg, float soundDbAbove, int confidence) {
        this.peakG = peakG;
        this.speedBeforeKmh = speedBeforeKmh;
        this.peakAngularRadPerSec = peakAngularRadPerSec;
        this.tiltDeg = tiltDeg;
        this.soundDbAbove = soundDbAbove;
        this.confidence = confidence;
    }

    public static AccidentDetails from(AccidentDetector.Result r) {
        return new AccidentDetails(r.peakG, r.speedBeforeKmh, r.peakAngularSpeedRadPerSec,
                r.orientationChangeDeg, r.soundDbAbove, r.score);
    }
}
