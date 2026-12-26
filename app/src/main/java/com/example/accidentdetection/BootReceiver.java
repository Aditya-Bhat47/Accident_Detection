
package com.example.accidentdetection;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import androidx.core.content.ContextCompat;

import com.example.accidentdetection.utils.DrivingModeManager;
import com.example.accidentdetection.utils.ProfileGate;

public class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "BootReceiver";

    @Override
    public void onReceive(Context ctx, Intent intent) {

        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            return;
        }

        // Vehicle detection is forgotten after a reboot, so register it again.
        DrivingModeManager.sync(ctx);

        SharedPreferences prefs =
                ctx.getSharedPreferences("app_prefs", Context.MODE_PRIVATE);

        boolean monitoringEnabled =
                prefs.getBoolean("monitoring_enabled", false);

        if (!monitoringEnabled) {
            Log.d(TAG, "Monitoring was disabled. Not restarting.");
            return;
        }

        if (!ProfileGate.isComplete(ctx)) {
            Log.w(TAG, "Profile is incomplete. Not restarting monitoring.");
            prefs.edit().putBoolean("monitoring_enabled", false).apply();
            return;
        }

        // A location foreground service started from the background
        // needs background location access on Android 10 and later.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {

            boolean backgroundLocationGranted =
                    ContextCompat.checkSelfPermission(
                            ctx,
                            Manifest.permission.ACCESS_BACKGROUND_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED;

            if (!backgroundLocationGranted) {
                Log.w(TAG,
                        "Background location permission missing. "
                                + "Cannot restart monitoring after boot.");
                return;
            }
        }

        try {
            Intent serviceIntent =
                    new Intent(ctx, MonitoringService.class);

            serviceIntent.setAction(MonitoringService.ACTION_START);

            ContextCompat.startForegroundService(ctx, serviceIntent);

            Log.d(TAG, "Monitoring restart requested after boot.");

        } catch (Exception e) {
            Log.e(TAG, "Could not restart monitoring after boot.", e);
        }
    }
}
