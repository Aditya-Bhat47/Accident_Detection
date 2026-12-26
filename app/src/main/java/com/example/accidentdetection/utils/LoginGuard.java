package com.example.accidentdetection.utils;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Locks the login for a while after 5 wrong passwords, longer each time (30 s up to 8 min).
 * This only protects against someone trying passwords on this phone. The real protection
 * against password guessing must be on the server.
 */
public final class LoginGuard {

    private static final String K_FAILS = "login_fails";
    private static final String K_LEVEL = "login_lock_level";
    private static final String K_UNTIL = "login_locked_until";

    private final SharedPreferences prefs;

    public LoginGuard(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences("app_prefs", Context.MODE_PRIVATE);
    }

    public long remainingLockMs() {
        long left = prefs.getLong(K_UNTIL, 0L) - System.currentTimeMillis();
        if (left > LockPolicy.MAX_MS) {            // the clock was set back: do not lock for ever
            prefs.edit().remove(K_UNTIL).apply();
            return 0L;
        }
        return Math.max(0L, left);
    }

    public int attemptsLeft() {
        return Math.max(0, LockPolicy.MAX_ATTEMPTS - prefs.getInt(K_FAILS, 0));
    }

    /** @return true when this wrong password started a lock */
    public boolean recordFailure() {
        int fails = prefs.getInt(K_FAILS, 0) + 1;
        if (fails >= LockPolicy.MAX_ATTEMPTS) {
            int level = prefs.getInt(K_LEVEL, 0);
            prefs.edit()
                    .putInt(K_FAILS, 0)
                    .putInt(K_LEVEL, level + 1)
                    .putLong(K_UNTIL, System.currentTimeMillis() + LockPolicy.durationMs(level))
                    .apply();
            return true;
        }
        prefs.edit().putInt(K_FAILS, fails).apply();
        return false;
    }

    /** A correct password clears everything. */
    public void reset() {
        prefs.edit().remove(K_FAILS).remove(K_LEVEL).remove(K_UNTIL).apply();
    }
}
