package com.example.accidentdetection.utils;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;

import androidx.core.app.NotificationCompat;

/**
 * Android accepts an SMS request long before the message leaves the phone. When the result comes
 * back as a failure (no signal, no SIM, no balance) the user has to be told, loudly, and offered
 * the two things that help: call 112, or try again.
 */
public final class DeliveryAlerts {

    private DeliveryAlerts() { }

    public static final String ACTION_RETRY = "com.example.accidentdetection.SMS_RETRY";

    private static final String CHANNEL_ID = "sms_delivery";
    private static final int NOTIFICATION_ID = 103;

    public static void notifyFailure(Context context, boolean allFailed) {
        Context app = context.getApplicationContext();
        NotificationManager manager =
                (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ID, "Alert delivery problems", NotificationManager.IMPORTANCE_HIGH));
        }

        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent call = PendingIntent.getActivity(app, 21,
                new Intent(Intent.ACTION_DIAL, Uri.parse("tel:112")), flags);
        PendingIntent retry = PendingIntent.getBroadcast(app, 22,
                new Intent(app, SmsRetryReceiver.class).setAction(ACTION_RETRY), flags);

        String text = allFailed
                ? "No message left your phone. Call 112 or your contacts now."
                : "Some contacts may not have the message. Tap RETRY, or call them.";

        Notification notification = new NotificationCompat.Builder(app, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(allFailed ? "Emergency SMS NOT sent" : "Some emergency SMS failed")
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setContentIntent(call)
                .addAction(0, "CALL 112", call)
                .addAction(0, "RETRY", retry)
                .setAutoCancel(false)
                .build();
        manager.notify(NOTIFICATION_ID, notification);
    }

    public static void clear(Context context) {
        NotificationManager manager = (NotificationManager)
                context.getApplicationContext().getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) manager.cancel(NOTIFICATION_ID);
    }
}
