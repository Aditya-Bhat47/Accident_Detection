package com.example.accidentdetection.utils;

/** How long a login is locked after too many wrong passwords. Plain Java, tested on a PC. */
public final class LockPolicy {

    private LockPolicy() { }

    public static final int MAX_ATTEMPTS = 5;
    private static final long BASE_MS = 30_000L;      // 30 s the first time
    public static final long MAX_MS = 8 * 60_000L;   // never more than 8 minutes

    /** 30 s, then 60 s, 2 min, 4 min, 8 min (each lock doubles the next). level starts at 0. */
    public static long durationMs(int level) {
        long ms = BASE_MS;
        for (int i = 0; i < level && ms < MAX_MS; i++) ms *= 2;
        return Math.min(ms, MAX_MS);
    }
}
