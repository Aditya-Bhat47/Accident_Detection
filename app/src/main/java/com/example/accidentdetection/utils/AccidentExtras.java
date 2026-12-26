package com.example.accidentdetection.utils;

import android.content.Intent;

import com.example.accidentdetection.detection.AccidentDetails;

/** Carries what the sensors measured from MonitoringService to the alert screen. */
public final class AccidentExtras {

    private AccidentExtras() { }

    private static final String K_PEAK = "x_peak_g";
    private static final String K_SPEED = "x_speed";
    private static final String K_SPIN = "x_spin";
    private static final String K_TILT = "x_tilt";
    private static final String K_SOUND = "x_sound";
    private static final String K_CONF = "x_conf";

    public static void write(Intent intent, AccidentDetails d) {
        if (d == null) return;
        intent.putExtra(K_PEAK, d.peakG);
        intent.putExtra(K_SPEED, d.speedBeforeKmh);
        intent.putExtra(K_SPIN, d.peakAngularRadPerSec);
        intent.putExtra(K_TILT, d.tiltDeg);
        intent.putExtra(K_SOUND, d.soundDbAbove);
        intent.putExtra(K_CONF, d.confidence);
    }

    /** @return null when the intent carries no sensor data (manual SOS, test alert) */
    public static AccidentDetails read(Intent intent) {
        if (intent == null || !intent.hasExtra(K_PEAK)) return null;
        return new AccidentDetails(
                intent.getFloatExtra(K_PEAK, 0f),
                intent.getFloatExtra(K_SPEED, 0f),
                intent.getFloatExtra(K_SPIN, 0f),
                intent.getFloatExtra(K_TILT, 0f),
                intent.getFloatExtra(K_SOUND, 0f),
                intent.getIntExtra(K_CONF, 0));
    }
}
