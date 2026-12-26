package com.example.accidentdetection;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.example.accidentdetection.utils.DrivingModeManager;
import com.google.android.gms.location.ActivityTransition;
import com.google.android.gms.location.ActivityTransitionEvent;
import com.google.android.gms.location.ActivityTransitionResult;
import com.google.android.gms.location.DetectedActivity;

/** Receives "you started / stopped driving" from Google Play services. */
public class DrivingReceiver extends BroadcastReceiver {

    public static final String ACTION_TRANSITION = "com.example.accidentdetection.DRIVING_TRANSITION";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!ActivityTransitionResult.hasResult(intent)) return;
        ActivityTransitionResult result = ActivityTransitionResult.extractResult(intent);
        if (result == null) return;

        // Only the latest vehicle event matters
        ActivityTransitionEvent last = null;
        for (ActivityTransitionEvent event : result.getTransitionEvents()) {
            if (event.getActivityType() == DetectedActivity.IN_VEHICLE) last = event;
        }
        if (last == null) return;

        if (last.getTransitionType() == ActivityTransition.ACTIVITY_TRANSITION_ENTER) {
            final PendingResult pending = goAsync();     // the database check runs off the main thread
            DrivingModeManager.onDriveStarted(context, true, pending::finish);
        } else {
            DrivingModeManager.onDriveEnded(context);
        }
    }
}
