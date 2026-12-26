package com.example.accidentdetection.utils;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** The RETRY button on the "SMS failed" notification. */
public class SmsRetryReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!DeliveryAlerts.ACTION_RETRY.equals(intent.getAction())) return;
        final PendingResult pending = goAsync();       // the database work runs off the main thread
        SosHelper.retryLast(context, pending::finish);
    }
}
