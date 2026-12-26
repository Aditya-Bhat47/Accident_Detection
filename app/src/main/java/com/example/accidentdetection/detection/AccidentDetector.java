package com.example.accidentdetection.detection;

import java.util.Arrays;
import java.util.Locale;

/**
 * Multi-sensor accident detector.
 *
 * Pure Java (no Android classes) so it can be unit tested on a PC.
 * All times are milliseconds from ONE monotonic clock (SystemClock.elapsedRealtime()).
 *
 * FUSION MODEL
 * ------------
 * An impact only STARTS an evaluation. The decision is made 5.5 s later from five sensors:
 *
 *   Accelerometer : impact size, free-fall before it (= dropped phone), stillness after it
 *   GPS           : was travelling at speed before, has stopped after
 *   Gyroscope     : the phone spun / tumbled around the impact
 *   Gravity       : the phone ended up in a different orientation (it fell over)
 *   Microphone    : a sudden loud sound at the moment of the impact (graded by how loud)
 *
 * Hard vetoes (nothing can override these):
 *   - not travelling at speed before the impact (real mode)
 *   - vehicle still moving afterwards (speed back above 15 km/h)
 *   - phone kept moving afterwards (it is being handled / pothole / braking)
 *
 * Evidence points (need 80 of 100; demo mode needs 70 because it has no GPS):
 *   impact 35 | hard impact +10 | GPS stop +25 | stillness +10..15
 *   rotation (gyro or orientation) +8 | sound +4 (loud) or +7 (very loud) | free-fall -30
 *
 * Without rotation or sound, a clean crash scores 85. Rotation and sound can lift a
 * borderline crash over the line, but they can never rescue a dropped phone
 * (best case for a drop is 70) and they can never replace the GPS stop.
 */
public class AccidentDetector {

    public static class Result {
        public final float peakG;
        public final float speedBeforeKmh;
        public final float peakAngularSpeedRadPerSec;
        public final float orientationChangeDeg;
        public final boolean soundBurst;
        public final float soundDbAbove;      // loudness above the background noise, 0 = none
        public final int score;
        public final boolean dropSignature;
        public final String summary;

        Result(float peakG, float speedBeforeKmh, float peakAngularSpeedRadPerSec,
               float orientationChangeDeg, float soundDbAbove, int score,
               boolean dropSignature, String summary) {
            this.peakG = peakG;
            this.speedBeforeKmh = speedBeforeKmh;
            this.peakAngularSpeedRadPerSec = peakAngularSpeedRadPerSec;
            this.orientationChangeDeg = orientationChangeDeg;
            this.soundBurst = soundDbAbove >= SOUND_MIN_DB;
            this.soundDbAbove = soundDbAbove;
            this.score = score;
            this.dropSignature = dropSignature;
            this.summary = summary;
        }
    }

    public interface Listener {
        void onAccident(Result result);

        /** Optional: why an impact was ignored. Log it while tuning. */
        default void onRejected(String reason) { }
    }

    private static final float G = 9.80665f;

    // ---- Free-fall (dropped phone) ----
    private static final float FREEFALL_G = 0.6f;
    private static final long FREEFALL_MIN_MS = 80;
    private static final long FREEFALL_LINK_MS = 400;
    private static final int DROP_PENALTY = 30;

    // ---- Riding history ----
    private static final float RIDING_KMH = 20f;
    private static final long RIDING_MIN_MS = 8000;
    private static final long RIDING_GAP_MS = 3000;
    private static final long FAST_MEMORY_MS = 10_000;

    // ---- Speed after the impact ----
    private static final long SPEED_LAG_MS = 2500;
    private static final float STOPPED_KMH = 10f;
    private static final float RESUME_KMH = 15f;

    // ---- Stillness after the impact ----
    private static final float STILL_TOLERANCE_G = 0.15f;
    private static final float STILL_MIN_RATIO = 0.70f;
    private static final float STILL_GOOD_RATIO = 0.80f;

    // ---- Gyroscope and orientation ----
    private static final long GYRO_BUCKET_MS = 500;           // looks back 0.5 to 1 s before the impact
    private static final float ROTATION_RAD_S = 3.0f;         // about 170 deg/s
    private static final float ORIENTATION_DEG = 45f;
    private static final float GRAVITY_TAU_MS = 1000f;        // low-pass filter for "which way is down"

    // ---- Microphone ----
    private static final long SOUND_WINDOW_MS = 1000;         // burst within 1 s of the impact
    private static final float SOUND_MIN_DB = 12f;            // below this it is not a bang
    private static final float SOUND_LOUD_DB = 20f;           // very loud: a real crash sound
    private static final int BURST_MEMORY = 6;

    // ---- Timing ----
    private static final long SETTLE_MS = 1500;
    private static final long OBSERVE_MS = 4000;
    private static final long REARM_MS = 1000;
    private static final long COOLDOWN_MS = 60_000;

    // ---- Score ----
    private static final int BASE_IMPACT = 35;
    private static final int HARD_IMPACT = 10;
    private static final int GPS_STOP = 25;
    private static final int STILL_GOOD = 15;
    private static final int STILL_OK = 10;
    private static final int ROTATION_POINTS = 8;
    private static final int SOUND_POINTS = 7;                 // very loud bang
    private static final int SOUND_POINTS_SOFT = 4;            // noticeable bang
    private static final int TRIGGER_SCORE = 80;
    private static final int TRIGGER_SCORE_DEMO = 70;   // demo mode: no GPS, so the bar is lower

    private enum State { IDLE, SETTLING, OBSERVING }

    private final Listener listener;
    private final float threshold;
    private final boolean requireRiding;

    private State state = State.IDLE;
    private long blockedUntil = -1;

    // free-fall
    private long ffStart = -1, lastFfDuration = 0, lastFfEnd = -1;

    // GPS history
    private long rideStart = -1, lastFastTime = -1;
    private float lastFastKmh = 0;

    // gyro: peak of the last 0.5 to 1 s, kept with two buckets
    private long gyroBucketStart = -1;
    private float gyroCurMax = 0f, gyroPrevMax = 0f;

    // gravity direction (low-passed accelerometer)
    private boolean gravityValid = false;
    private float gx, gy, gz;                       // live estimate while IDLE
    private float refX, refY, refZ;                 // frozen at the impact
    private long lastAccelTime = -1;
    private double sumX, sumY, sumZ;                // average of still samples after impact

    // current event
    private long impactTime, observeStart;
    private float peakG, speedBefore, postMaxSpeed, peakAngular;
    private boolean dropSignature;
    private float soundDb;
    private int stillSamples, totalSamples, postFixes;

    // microphone: the last few bursts (time, loudness above the background)
    private final long[] burstTimes = new long[BURST_MEMORY];
    private final float[] burstDbs = new float[BURST_MEMORY];
    private int burstHead = 0;

    /**
     * @param sensitivity   0 = low, 1 = medium, 2 = high (from Settings)
     * @param requireRiding true for real use. false = demo mode (no GPS needed).
     */
    public AccidentDetector(int sensitivity, boolean requireRiding, Listener listener) {
        this.threshold = thresholdFor(sensitivity);
        this.requireRiding = requireRiding;
        this.listener = listener;
        Arrays.fill(burstTimes, -1L);
    }

    public static float thresholdFor(int sensitivity) {
        switch (sensitivity) {
            case 0:  return 4.5f;
            case 2:  return 2.5f;
            default: return 3.5f;
        }
    }

    // ------------------------------------------------------------------
    // Inputs
    // ------------------------------------------------------------------

    /** Every accelerometer reading (m/s squared, gravity included). */
    public void onAccelerometer(float x, float y, float z, long timeMs) {
        float g = (float) Math.sqrt(x * x + y * y + z * z) / G;
        trackFreeFall(g, timeMs);
        if (state == State.IDLE) trackGravity(x, y, z, g, timeMs);
        lastAccelTime = timeMs;

        if (timeMs < blockedUntil) return;

        switch (state) {
            case IDLE:
                if (g >= threshold) onImpact(g, timeMs);
                break;

            case SETTLING:
                if (g > peakG) peakG = g;
                if (timeMs - impactTime >= SETTLE_MS) {
                    state = State.OBSERVING;
                    observeStart = timeMs;
                    stillSamples = 0;
                    totalSamples = 0;
                    sumX = sumY = sumZ = 0;
                }
                break;

            case OBSERVING:
                totalSamples++;
                if (Math.abs(g - 1f) < STILL_TOLERANCE_G) {
                    stillSamples++;
                    sumX += x;
                    sumY += y;
                    sumZ += z;
                }
                if (timeMs - observeStart >= OBSERVE_MS) evaluate(timeMs);
                break;
        }
    }

    /** Every gyroscope reading (rad/s). Optional: phones without a gyroscope simply never call it. */
    public void onGyroscope(float x, float y, float z, long timeMs) {
        float w = (float) Math.sqrt(x * x + y * y + z * z);

        if (gyroBucketStart < 0 || timeMs - gyroBucketStart >= GYRO_BUCKET_MS) {
            gyroPrevMax = gyroCurMax;
            gyroCurMax = 0f;
            gyroBucketStart = timeMs;
        }
        if (w > gyroCurMax) gyroCurMax = w;

        if (state != State.IDLE && w > peakAngular) peakAngular = w;
    }

    /** Old form: a burst of unknown loudness is treated as a loud one. */
    public void onSoundBurst(long burstTimeMs) {
        onSoundBurst(burstTimeMs, SOUND_LOUD_DB);
    }

    /**
     * Optional microphone input. Call it ONLY when the microphone reports a NEW burst.
     *
     * @param dbAboveBackground how many dB louder the burst was than the background noise
     *                          (measured against a moving average, so wind and engine noise
     *                          do not matter). Raw audio never reaches the detector.
     */
    public void onSoundBurst(long burstTimeMs, float dbAboveBackground) {
        burstTimes[burstHead] = burstTimeMs;
        burstDbs[burstHead] = dbAboveBackground;
        burstHead = (burstHead + 1) % BURST_MEMORY;

        if (state != State.IDLE && Math.abs(burstTimeMs - impactTime) <= SOUND_WINDOW_MS
                && dbAboveBackground > soundDb) {
            soundDb = dbAboveBackground;
        }
    }

    private float loudestBurstNear(long t) {
        float best = 0f;
        for (int i = 0; i < BURST_MEMORY; i++) {
            if (burstTimes[i] >= 0 && Math.abs(burstTimes[i] - t) <= SOUND_WINDOW_MS
                    && burstDbs[i] > best) {
                best = burstDbs[i];
            }
        }
        return best;
    }

    /** Every trusted GPS speed update in km/h. */
    public void onSpeed(float kmh, long timeMs) {
        if (kmh >= RIDING_KMH) {
            if (rideStart < 0 || timeMs - lastFastTime > RIDING_GAP_MS) rideStart = timeMs;
            lastFastTime = timeMs;
            lastFastKmh = kmh;
        }

        if (state == State.OBSERVING && timeMs - impactTime >= SPEED_LAG_MS) {
            postFixes++;
            if (kmh > postMaxSpeed) postMaxSpeed = kmh;
            if (requireRiding && kmh >= RESUME_KMH) {
                reject(timeMs, String.format(Locale.US,
                        "Ignored: still moving at %.0f km/h after the impact "
                                + "(phone fell inside the vehicle, or a pothole)", kmh));
            }
        }
    }

    public void reset() {
        state = State.IDLE;
        blockedUntil = -1;
        rideStart = -1;
        lastFastTime = -1;
        lastFastKmh = 0;
        ffStart = -1;
        lastFfDuration = 0;
        lastFfEnd = -1;
        gyroBucketStart = -1;
        gyroCurMax = gyroPrevMax = 0f;
        gravityValid = false;
        Arrays.fill(burstTimes, -1L);
        burstHead = 0;
        soundDb = 0f;
    }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    private void trackFreeFall(float g, long t) {
        if (g < FREEFALL_G) {
            if (ffStart < 0) ffStart = t;
        } else if (ffStart >= 0) {
            lastFfDuration = t - ffStart;
            lastFfEnd = t;
            ffStart = -1;
        }
    }

    /** Slow low-pass filter that follows gravity. Ignores the impact itself. */
    private void trackGravity(float x, float y, float z, float g, long t) {
        if (g >= threshold || g < FREEFALL_G) return;     // do not let an impact leak in
        if (!gravityValid || lastAccelTime < 0) {
            gx = x; gy = y; gz = z;
            gravityValid = true;
            return;
        }
        float dt = Math.max(1, Math.min(200, t - lastAccelTime));
        float a = dt / (GRAVITY_TAU_MS + dt);
        gx += a * (x - gx);
        gy += a * (y - gy);
        gz += a * (z - gz);
    }

    private void onImpact(float g, long t) {
        boolean wasRiding = rideStart >= 0
                && lastFastTime - rideStart >= RIDING_MIN_MS
                && t - lastFastTime <= FAST_MEMORY_MS;

        if (requireRiding && !wasRiding) {
            blockedUntil = t + REARM_MS;
            listener.onRejected(String.format(Locale.US,
                    "Ignored %.1fg impact: phone was not travelling at speed "
                            + "(dropped while stationary or walking)", g));
            return;
        }

        state = State.SETTLING;
        impactTime = t;
        peakG = g;
        speedBefore = requireRiding ? lastFastKmh : 0f;
        postFixes = 0;
        postMaxSpeed = 0f;

        dropSignature = lastFfEnd >= 0
                && lastFfDuration >= FREEFALL_MIN_MS
                && (t - lastFfEnd) <= FREEFALL_LINK_MS;

        // rotation just before and during the impact
        peakAngular = Math.max(gyroPrevMax, gyroCurMax);

        // a sound burst that was already heard just before the impact
        soundDb = loudestBurstNear(t);

        // freeze "which way was down" before the crash
        refX = gx; refY = gy; refZ = gz;
    }

    private float orientationChangeDeg() {
        if (!gravityValid || stillSamples < 10) return 0f;
        double ax = sumX / stillSamples, ay = sumY / stillSamples, az = sumZ / stillSamples;
        double na = Math.sqrt(ax * ax + ay * ay + az * az);
        double nb = Math.sqrt((double) refX * refX + (double) refY * refY + (double) refZ * refZ);
        if (na < 1e-3 || nb < 1e-3) return 0f;
        double cos = (ax * refX + ay * refY + az * refZ) / (na * nb);
        cos = Math.max(-1.0, Math.min(1.0, cos));
        return (float) Math.toDegrees(Math.acos(cos));
    }

    private void evaluate(long t) {
        float stillRatio = totalSamples == 0 ? 0f : (float) stillSamples / totalSamples;

        // ---- hard vetoes ----
        if (stillRatio < STILL_MIN_RATIO) {
            reject(t, String.format(Locale.US,
                    "Ignored: phone kept moving after the impact (%.0f%% still) "
                            + "- pothole, braking or the phone was picked up", stillRatio * 100));
            return;
        }
        if (requireRiding && postMaxSpeed >= RESUME_KMH) {
            reject(t, "Ignored: vehicle kept moving after the impact");
            return;
        }

        // ---- evidence ----
        float orient = orientationChangeDeg();
        boolean rotation = peakAngular >= ROTATION_RAD_S || orient >= ORIENTATION_DEG;
        boolean stopVerified = !requireRiding || (postFixes > 0 && postMaxSpeed <= STOPPED_KMH);

        int score = BASE_IMPACT;
        if (peakG >= threshold * 1.5f) score += HARD_IMPACT;
        if (stopVerified) score += GPS_STOP;
        score += stillRatio >= STILL_GOOD_RATIO ? STILL_GOOD : STILL_OK;
        if (rotation) score += ROTATION_POINTS;
        score += soundDb >= SOUND_LOUD_DB ? SOUND_POINTS
                : soundDb >= SOUND_MIN_DB ? SOUND_POINTS_SOFT : 0;
        if (dropSignature) score -= DROP_PENALTY;

        String evidence = String.format(Locale.US,
                "peak %.1fg, %.0f km/h before, rotation %.1f rad/s, tilt %.0f deg, sound %s",
                peakG, speedBefore, peakAngular, orient,
                soundDb >= SOUND_MIN_DB ? String.format(Locale.US, "+%.0f dB", soundDb) : "none");

        int needed = requireRiding ? TRIGGER_SCORE : TRIGGER_SCORE_DEMO;
        if (score < needed) {
            reject(t, String.format(Locale.US,
                    "Ignored: confidence %d/100 is below %d%s [%s]",
                    score, needed,
                    dropSignature ? " (free-fall = dropped phone)" : "", evidence));
            return;
        }

        state = State.IDLE;
        blockedUntil = t + COOLDOWN_MS;
        listener.onAccident(new Result(peakG, speedBefore, peakAngular, orient,
                soundDb, score, dropSignature,
                evidence + ", confidence " + score + "/100"));
    }

    private void reject(long t, String reason) {
        state = State.IDLE;
        blockedUntil = t + REARM_MS;
        listener.onRejected(reason);
    }
}
