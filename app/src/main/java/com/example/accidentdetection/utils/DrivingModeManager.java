package com.example.accidentdetection.utils;

import android.Manifest;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import androidx.core.content.ContextCompat;

import com.example.accidentdetection.DrivingReceiver;
import com.example.accidentdetection.MonitoringService;
import com.example.accidentdetection.database.AppDatabase;
import com.google.android.gms.location.ActivityRecognition;
import com.google.android.gms.location.ActivityTransition;
import com.google.android.gms.location.ActivityTransitionRequest;
import com.google.android.gms.location.DetectedActivity;

import java.util.ArrayList;
import java.util.List;

/**
 * "Driving mode": monitoring starts by itself when the phone says you are in a vehicle, and
 * stops by itself some minutes after you get out. It only stops what IT started: if you
 * switched monitoring on yourself, it is never switched off for you.
 *
 * Uses Google Play services' vehicle detection (Activity Recognition transitions). It needs the
 * "Physical activity" permission, and "Allow all the time" location so the monitoring service
 * may be started in the background.
 */
public final class DrivingModeManager {

    private DrivingModeManager() { }

    private static final String TAG = "DrivingMode";

    public static final String KEY_DRIVING_MODE = "driving_mode";        // the setting
    public static final String KEY_DRIVING_STARTED = "driving_started";  // this run was started by it

    private static final int REQUEST_CODE = 4711;

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("app_prefs", Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context c) {
        return prefs(c).getBoolean(KEY_DRIVING_MODE, false);
    }

    /** Needed from Android 10. Older versions have no runtime permission for this. */
    public static boolean hasPermission(Context c) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                || ContextCompat.checkSelfPermission(c, Manifest.permission.ACTIVITY_RECOGNITION)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean hasBackgroundLocation(Context c) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                || ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    // ------------------------------------------------------------------
    // Registration with Google Play services
    // ------------------------------------------------------------------

    /** Makes the registration match the setting. Safe to call as often as you like. */
    public static void sync(Context context) {
        Context app = context.getApplicationContext();
        if (isEnabled(app) && hasPermission(app)) register(app);
        else unregister(app);
    }

    private static PendingIntent pendingIntent(Context app) {
        Intent intent = new Intent(app, DrivingReceiver.class).setAction(DrivingReceiver.ACTION_TRANSITION);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            flags |= PendingIntent.FLAG_MUTABLE;     // Play services adds the result to this intent
        }
        return PendingIntent.getBroadcast(app, REQUEST_CODE, intent, flags);
    }

    private static void register(Context app) {
        List<ActivityTransition> transitions = new ArrayList<>();
        transitions.add(new ActivityTransition.Builder()
                .setActivityType(DetectedActivity.IN_VEHICLE)
                .setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_ENTER)
                .build());
        transitions.add(new ActivityTransition.Builder()
                .setActivityType(DetectedActivity.IN_VEHICLE)
                .setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_EXIT)
                .build());
        try {
            ActivityRecognition.getClient(app)
                    .requestActivityTransitionUpdates(new ActivityTransitionRequest(transitions),
                            pendingIntent(app))
                    .addOnSuccessListener(unused -> Log.d(TAG, "Vehicle detection is on"))
                    .addOnFailureListener(e -> Log.w(TAG, "Vehicle detection failed: " + e.getMessage()));
        } catch (SecurityException e) {
            Log.w(TAG, "Physical activity permission missing", e);
        }
    }

    private static void unregister(Context app) {
        try {
            ActivityRecognition.getClient(app).removeActivityTransitionUpdates(pendingIntent(app));
        } catch (SecurityException ignored) {
        }
    }

    // ------------------------------------------------------------------
    // What happens when you start or stop driving
    // ------------------------------------------------------------------

    /**
     * @param fromBackground true for a real vehicle event (the phone may be in a pocket)
     * @param done           called when finished (the broadcast receiver needs this), may be null
     */
    public static void onDriveStarted(Context context, boolean fromBackground, Runnable done) {
        final Context app = context.getApplicationContext();

        if (!isEnabled(app)) {
            finish(done);
            return;
        }

        if (MonitoringService.running) {
            // Already monitoring: only cancel a pending "driving ended" stop.
            tell(app, MonitoringService.ACTION_DRIVE_STARTED);
            finish(done);
            return;
        }

        AppDatabase.executor.execute(() -> {
            try {
                boolean hasContacts = !AppDatabase.get(app).contactDao().getAllNow().isEmpty();
                boolean locationOk = ContextCompat.checkSelfPermission(app,
                        Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
                boolean backgroundOk = !fromBackground || hasBackgroundLocation(app);

                boolean profileOk = ProfileGate.isComplete(app);

                if (!hasContacts || !locationOk || !backgroundOk || !profileOk) {
                    Log.w(TAG, "Not starting: contacts=" + hasContacts + ", location=" + locationOk
                            + ", background location=" + backgroundOk + ", profile=" + profileOk);
                    return;
                }

                prefs(app).edit().putBoolean("monitoring_enabled", true).apply();
                Intent start = new Intent(app, MonitoringService.class)
                        .setAction(MonitoringService.ACTION_START)
                        .putExtra(MonitoringService.EXTRA_FROM_DRIVING, true);
                try {
                    ContextCompat.startForegroundService(app, start);
                    Log.i(TAG, "Monitoring started by driving mode");
                } catch (Exception e) {
                    Log.w(TAG, "Android refused to start the service", e);
                    prefs(app).edit().putBoolean("monitoring_enabled", false).apply();
                }
            } finally {
                finish(done);
            }
        });
    }

    public static void onDriveEnded(Context context) {
        Context app = context.getApplicationContext();
        if (MonitoringService.running && prefs(app).getBoolean(KEY_DRIVING_STARTED, false)) {
            tell(app, MonitoringService.ACTION_DRIVE_ENDED);
        }
    }

    /** For testing without driving (Settings shows buttons in debug builds). */
    public static void simulate(Context context, boolean enter) {
        if (enter) onDriveStarted(context, false, null);
        else onDriveEnded(context);
    }

    private static void tell(Context app, String action) {
        if (!MonitoringService.running) return;
        try {
            app.startService(new Intent(app, MonitoringService.class).setAction(action));
        } catch (IllegalStateException e) {
            Log.w(TAG, "Could not reach the running service", e);
        }
    }

    private static void finish(Runnable done) {
        if (done != null) done.run();
    }
}
