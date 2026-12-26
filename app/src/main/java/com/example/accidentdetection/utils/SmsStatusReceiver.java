
package com.example.accidentdetection.utils;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public class SmsStatusReceiver extends BroadcastReceiver {

    public static final String ACTION_SMS_SENT =
            "com.example.accidentdetection.SMS_SENT";

    public static final String ACTION_SMS_DELIVERED =
            "com.example.accidentdetection.SMS_DELIVERED";

    public static final String EXTRA_HISTORY_ID = "history_id";

    @Override
    public void onReceive(Context context, Intent intent) {

        if (intent == null || intent.getAction() == null) {
            return;
        }

        int historyId = intent.getIntExtra(EXTRA_HISTORY_ID, -1);

        if (ACTION_SMS_SENT.equals(intent.getAction())) {

            boolean successful = getResultCode() == Activity.RESULT_OK;

            Log.d("SMS_STATUS",
                    successful ? "SMS part sent" : "SMS part failed");

            if (historyId != -1) {
                SosHelper.recordSmsSentResult(
                        context,
                        historyId,
                        successful
                );
            }

        } else if (ACTION_SMS_DELIVERED.equals(intent.getAction())) {

            if (getResultCode() == Activity.RESULT_OK) {
                Log.d("SMS_STATUS", "SMS part delivered");
            } else {
                Log.d("SMS_STATUS",
                        "Delivery not confirmed. Result code: "
                                + getResultCode());
            }
        }
    }
}
