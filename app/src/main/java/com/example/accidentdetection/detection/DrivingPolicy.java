package com.example.accidentdetection.detection;

/**
 * The rule for when driving mode may switch monitoring off again.
 * Plain Java so the most safety-critical part of driving mode can be tested on a PC.
 *
 * After a crash the vehicle stops too, so "you left the vehicle" must NEVER be allowed to
 * switch monitoring off while an alert is active or soon after one.
 */
public final class DrivingPolicy {

    private DrivingPolicy() { }

    /** How long after leaving the vehicle before monitoring stops (traffic lights, fuel...). */
    public static final long END_GRACE_MS = 10 * 60 * 1000L;
    /** No automatic stop this soon after an alert. */
    public static final long ALERT_QUIET_MS = 30 * 60 * 1000L;
    /** If the stop was postponed, look again after this long. */
    public static final long RECHECK_MS = 5 * 60 * 1000L;

    public enum Decision { DO_NOTHING, WAIT, STOP }

    /**
     * @param startedByDrivingMode true only when driving mode (not the user) started monitoring
     * @param alertActive          an alert is pending or on screen
     * @param msSinceLastAlert     milliseconds since the last alert, or -1 if there was none
     */
    public static Decision afterGrace(boolean serviceRunning, boolean startedByDrivingMode,
                                      boolean alertActive, long msSinceLastAlert) {
        if (!serviceRunning || !startedByDrivingMode) return Decision.DO_NOTHING;   // the user's choice wins
        if (alertActive) return Decision.WAIT;
        if (msSinceLastAlert >= 0 && msSinceLastAlert < ALERT_QUIET_MS) return Decision.WAIT;
        return Decision.STOP;
    }
}
