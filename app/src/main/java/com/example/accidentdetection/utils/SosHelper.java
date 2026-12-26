package com.example.accidentdetection.utils;

import android.Manifest;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.telephony.SmsManager;

import androidx.core.content.ContextCompat;

import com.example.accidentdetection.database.AppDatabase;
import com.example.accidentdetection.database.Contact;
import com.example.accidentdetection.database.HistoryEntry;
import com.example.accidentdetection.detection.AccidentDetails;
import com.example.accidentdetection.detection.EventDetails;
import com.example.accidentdetection.detection.SeverityAssessor;
import com.example.accidentdetection.detection.SeverityAssessor.Severity;
import com.example.accidentdetection.service.TrackingService;
import com.example.accidentdetection.ui.SettingsActivity;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.android.gms.tasks.CancellationTokenSource;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

public class SosHelper {

    public static final String TYPE_AUTO = "Auto-detected";
    public static final String TYPE_MANUAL = "Manual SOS";
    public static final String TYPE_TEST = "Test alert";

    private static final long LOCATION_TIMEOUT_MS = 8000;

    public interface Callback {
        /** Always called on the main thread. */
        void onDone(int recipientsReached);
    }

    // =====================================================================
    // Public API
    // =====================================================================

    private static final class Job {
        final String type;
        final AccidentDetails details;      // null for a manual SOS
        final boolean noResponse;           // the countdown ran out unanswered
        final Callback callback;

        Job(String type, AccidentDetails details, boolean noResponse, Callback callback) {
            this.type = type;
            this.details = details;
            this.noResponse = noResponse;
            this.callback = callback;
        }
    }

    private static final class Outgoing {
        final String phone;
        final String message;

        Outgoing(String phone, String message) {
            this.phone = phone;
            this.message = message;
        }
    }

    /** Manual SOS: no sensor data, so no severity estimate. */
    public static void sendSos(Context context, String type, Callback callback) {
        sendSos(context, type, null, false, callback);
    }

    /**
     * Gets the location, texts the contacts (and, for severe accidents, the police and
     * hospital numbers from Settings), logs it, then calls the callback.
     *
     * @param details    what the sensors measured (null for a manual SOS)
     * @param noResponse true when the countdown ended without the user answering
     */
    public static void sendSos(Context context, String type, AccidentDetails details,
                               boolean noResponse, Callback callback) {
        final Context app = context.getApplicationContext();
        final Job job = new Job(type, details, noResponse, callback);
        final Handler main = new Handler(Looper.getMainLooper());
        final AtomicBoolean handled = new AtomicBoolean(false);

        // Safety net: never wait more than 8 seconds for GPS
        final Runnable timeout = () -> {
            if (handled.compareAndSet(false, true)) dispatch(app, job, null);
        };
        main.postDelayed(timeout, LOCATION_TIMEOUT_MS);

        if (!has(app, Manifest.permission.ACCESS_FINE_LOCATION)) {
            main.removeCallbacks(timeout);
            if (handled.compareAndSet(false, true)) dispatch(app, job, null);
            return;
        }

        final FusedLocationProviderClient fused =
                LocationServices.getFusedLocationProviderClient(app);
        try {
            fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY,
                            new CancellationTokenSource().getToken())
                    .addOnSuccessListener(loc -> {
                        if (loc != null) {
                            resolve(handled, main, timeout, app, job, loc);
                        } else {
                            fused.getLastLocation().addOnCompleteListener(t ->
                                    resolve(handled, main, timeout, app, job,
                                            t.isSuccessful() ? t.getResult() : null));
                        }
                    })
                    .addOnFailureListener(e -> resolve(handled, main, timeout, app, job, null));
        } catch (SecurityException e) {
            resolve(handled, main, timeout, app, job, null);
        }
    }

    /** Writes a History row without sending anything (used for cancelled alerts). */
    public static void logHistory(Context context, String type, String status, String mapLink) {
        logHistory(context, type, status, mapLink, null);
    }

    /** @param details EventDetails.encode() text, or null */
    public static void logHistory(Context context, String type, String status, String mapLink,
                                  String details) {
        final Context app = context.getApplicationContext();
        HistoryEntry e = new HistoryEntry();
        e.timestamp = System.currentTimeMillis();
        e.type = type;
        e.status = status;
        e.mapLink = mapLink == null ? "" : mapLink;
        e.details = details;
        AppDatabase.executor.execute(() -> AppDatabase.get(app).historyDao().insert(e));
    }

    /**
     * True when this alert will also text the police / hospital numbers from Settings.
     * Only automatic detections of SEVERE or CRITICAL accidents, only when the user turned
     * it on and entered a valid number. Never for a manual SOS, a test or demo mode.
     */
    public static boolean willAlertServices(Context context, String type, Severity severity) {
        if (severity == null || !TYPE_AUTO.equals(type) || !severity.alertsServices()) return false;
        SharedPreferences p = context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE);
        if (!p.getBoolean(SettingsActivity.KEY_SERVICES_ENABLED, false)) return false;
        return PhoneValidator.isValid(p.getString(SettingsActivity.KEY_POLICE_PHONE, ""))
                || PhoneValidator.isValid(p.getString(SettingsActivity.KEY_HOSPITAL_PHONE, ""));
    }

    // =====================================================================
    // Internals
    // =====================================================================

    /**
     * The RETRY button: sends the last emergency message to the contacts again.
     * Contacts who already received it get a second copy, which is better than one who got none.
     */
    public static void retryLast(Context context, Runnable done) {
        final Context app = context.getApplicationContext();
        AppDatabase.executor.execute(() -> {
            try {
                SharedPreferences p = app.getSharedPreferences("app_prefs", Context.MODE_PRIVATE);
                String message = p.getString("last_sos_message", "");
                long sentAt = p.getLong("last_sos_time", 0L);
                boolean fresh = message != null && !message.isEmpty()
                        && System.currentTimeMillis() - sentAt < 6L * 60 * 60 * 1000;
                if (!fresh) return;

                AppDatabase db = AppDatabase.get(app);
                List<Contact> contacts = db.contactDao().getAllNow();

                HistoryEntry entry = new HistoryEntry();
                entry.timestamp = System.currentTimeMillis();
                entry.type = "SOS retry";
                entry.status = "SMS requested";
                entry.mapLink = "";
                int historyId = (int) db.historyDao().insert(entry);

                DeliveryAlerts.clear(app);
                int accepted = sendSms(app, contacts,
                        "(REPEAT: my earlier message may not have arrived)\n" + message, historyId);
                if (accepted == 0) {
                    db.historyDao().updateStatus(historyId, "SMS failed");
                    DeliveryAlerts.notifyFailure(app, true);
                }
            } finally {
                if (done != null) done.run();
            }
        });
    }

    public interface TextCallback {
        /** Always called on the main thread. */
        void onText(String text);
    }

    /**
     * Builds the texts a REAL alert would send, without sending anything.
     * Used by test alerts so you can read the wording safely.
     */
    public static void buildPreview(Context context, AccidentDetails details, boolean noResponse,
                                    TextCallback callback) {
        final Context app = context.getApplicationContext();
        AppDatabase.executor.execute(() -> {
            List<Contact> contacts = AppDatabase.get(app).contactDao().getAllNow();
            SharedPreferences p = app.getSharedPreferences("app_prefs", Context.MODE_PRIVATE);

            Severity severity = SeverityAssessor.assess(details, noResponse);
            AlertMessages.Victim victim = readVictim(p, contacts);
            String link = "https://maps.google.com/?q=16.306652,80.436540";      // example location
            String time = new SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(new Date());

            StringBuilder sb = new StringBuilder();
            sb.append("TO YOUR ").append(contacts.size())
                    .append(contacts.size() == 1 ? " CONTACT:\n" : " CONTACTS:\n")
                    .append(AlertMessages.forContacts(victim, severity, true, link, "", "", time));

            if (willAlertServices(app, TYPE_AUTO, severity)) {
                String police = p.getString(SettingsActivity.KEY_POLICE_PHONE, "");
                String hospital = p.getString(SettingsActivity.KEY_HOSPITAL_PHONE, "");
                if (PhoneValidator.isValid(police)) {
                    sb.append("\n\n----\nTO POLICE (").append(police).append("):\n")
                            .append(AlertMessages.forPolice(victim, severity, noResponse, link, time));
                }
                if (PhoneValidator.isValid(hospital) && !hospital.equals(police)) {
                    sb.append("\n\n----\nTO HOSPITAL (").append(hospital).append("):\n")
                            .append(AlertMessages.forHospital(victim, severity, noResponse, link, time));
                }
            } else if (severity.alertsServices()) {
                sb.append("\n\n----\nPolice and hospital are not set up in Settings, so they would not be texted.");
            } else {
                sb.append("\n\n----\nSeverity is below SEVERE, so police and hospital would not be texted.");
            }

            new Handler(Looper.getMainLooper()).post(() -> {
                if (callback != null) callback.onText(sb.toString());
            });
        });
    }

    private static void resolve(AtomicBoolean handled, Handler main, Runnable timeout,
                                Context app, Job job, Location loc) {
        if (handled.compareAndSet(false, true)) {
            main.removeCallbacks(timeout);
            dispatch(app, job, loc);
        }
    }

    private static void dispatch(Context app, Job job, Location loc) {
        AppDatabase.executor.execute(() -> {
            AppDatabase db = AppDatabase.get(app);
            List<Contact> contacts = db.contactDao().getAllNow();
            SharedPreferences p = app.getSharedPreferences("app_prefs", Context.MODE_PRIVATE);

            boolean auto = job.details != null;
            Severity severity = auto ? SeverityAssessor.assess(job.details, job.noResponse)
                    : SeverityAssessor.unknown();

            String link = loc == null ? "" : mapLink(loc);
            long now = System.currentTimeMillis();
            String time = new SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
                    .format(new Date(now));

            AlertMessages.Victim victim = readVictim(p, contacts);
            NearbyServicesCache.Lines near = NearbyServicesCache.describe(app, loc);

            // 1. Emergency contacts: the full message
            List<Outgoing> outgoing = new ArrayList<>();
            String contactText = AlertMessages.forContacts(victim, severity, auto, link,
                    near.hospital, near.police, time);
            // kept so the RETRY button can send the same message again (ignored after 6 hours)
            p.edit().putString("last_sos_message", contactText).putLong("last_sos_time", now).apply();
            for (Contact c : contacts) outgoing.add(new Outgoing(c.phone, contactText));
            final int contactCount = outgoing.size();

            // 2. Police station and hospital numbers from Settings (severe accidents only)
            if (willAlertServices(app, job.type, severity)) {
                String police = p.getString(SettingsActivity.KEY_POLICE_PHONE, "");
                String hospital = p.getString(SettingsActivity.KEY_HOSPITAL_PHONE, "");
                if (PhoneValidator.isValid(police)) {
                    outgoing.add(new Outgoing(police,
                            AlertMessages.forPolice(victim, severity, job.noResponse, link, time)));
                }
                if (PhoneValidator.isValid(hospital) && !hospital.equals(police)) {
                    outgoing.add(new Outgoing(hospital,
                            AlertMessages.forHospital(victim, severity, job.noResponse, link, time)));
                }
            }

            // Create the history record before sending SMS.
            HistoryEntry entry = new HistoryEntry();
            entry.timestamp = now;
            entry.type = auto ? job.type + " - " + severity.label() : job.type;
            entry.status = "SMS requested";
            entry.mapLink = link;

            int historyId = (int) db.historyDao().insert(entry);

            // Send SMS and attach callbacks to every message part.
            boolean[] accepted = sendBatch(app, outgoing, historyId);

            int reached = 0;
            boolean anyAccepted = false;
            for (int i = 0; i < accepted.length; i++) {
                if (accepted[i]) {
                    anyAccepted = true;
                    if (i < contactCount) reached++;
                }
            }
            if (!anyAccepted) {
                db.historyDao().updateStatus(historyId, "SMS failed");
            }

            boolean servicesTexted = false;
            for (int i = contactCount; i < accepted.length; i++) {
                if (accepted[i]) servicesTexted = true;
            }
            db.historyDao().updateDetails(historyId,
                    EventDetails.from(job.details, severity, job.noResponse, reached,
                            servicesTexted).encode());

            final int contactsReached = reached;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (contactsReached > 0) {
                    maybeAutoCall(app, contacts);
                    startTracking(app);
                }
                if (job.callback != null) {
                    job.callback.onDone(contactsReached);
                }
            });
        });
    }

    private static AlertMessages.Victim readVictim(SharedPreferences p, List<Contact> contacts) {
        AlertMessages.Victim v = new AlertMessages.Victim();
        v.name = p.getString("med_name", "");
        v.bloodGroup = p.getString("med_blood", "");
        v.allergies = p.getString("med_allergies", "");
        v.conditions = p.getString("med_conditions", "");
        v.doctorPhone = p.getString("med_doctor", "");
        v.customMessage = p.getString(SettingsActivity.KEY_SOS_MESSAGE, SettingsActivity.DEFAULT_MESSAGE);
        v.primaryContactPhone = contacts.isEmpty() ? "" : contacts.get(0).phone;   // sorted primary first
        return v;
    }

    private static String mapLink(Location loc) {
        return String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f",
                loc.getLatitude(), loc.getLongitude());
    }

    private static final String SMS_PREFS = "sms_status";
    private static final Object SMS_STATUS_LOCK = new Object();

    /** Same text to every contact (used by the "I am safe" message). */
    private static int sendSms(Context app, List<Contact> contacts, String message, int historyId) {
        List<Outgoing> items = new ArrayList<>();
        if (contacts != null) {
            for (Contact c : contacts) items.add(new Outgoing(c.phone, message));
        }
        int accepted = 0;
        for (boolean ok : sendBatch(app, items, historyId)) if (ok) accepted++;
        return accepted;
    }

    /**
     * Sends a (possibly different) text to every recipient and tracks every SMS part
     * under one history record.
     *
     * @return one flag per recipient: did Android accept the send request
     */
    private static boolean[] sendBatch(Context app, List<Outgoing> items, int historyId) {
        boolean[] accepted = new boolean[items.size()];

        if (items.isEmpty() || !has(app, Manifest.permission.SEND_SMS)) {
            return accepted;
        }

        SmsManager sms;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            sms = app.getSystemService(SmsManager.class);
        } else {
            sms = SmsManager.getDefault();
        }
        if (sms == null) {
            return accepted;
        }

        // Split every message first: the total number of parts must be known up front.
        List<ArrayList<String>> allParts = new ArrayList<>();
        int totalParts = 0;
        for (Outgoing item : items) {
            ArrayList<String> parts = sms.divideMessage(item.message);
            allParts.add(parts);
            totalParts += parts == null ? 0 : parts.size();
        }
        if (totalParts == 0) {
            return accepted;
        }

        SharedPreferences prefs = app.getSharedPreferences(SMS_PREFS, Context.MODE_PRIVATE);
        String prefix = "sms_" + historyId + "_";

        synchronized (SMS_STATUS_LOCK) {
            prefs.edit()
                    .putInt(prefix + "total", totalParts)
                    .putInt(prefix + "completed", 0)
                    .putInt(prefix + "failed", 0)
                    .commit();
        }

        for (int recipientIndex = 0; recipientIndex < items.size(); recipientIndex++) {
            Outgoing item = items.get(recipientIndex);
            ArrayList<String> parts = allParts.get(recipientIndex);
            if (parts == null || parts.isEmpty()) {
                continue;
            }

            try {
                ArrayList<PendingIntent> sentIntents = new ArrayList<>();
                ArrayList<PendingIntent> deliveryIntents = new ArrayList<>();

                for (int partIndex = 0; partIndex < parts.size(); partIndex++) {
                    // Unique identity for every SMS part.
                    String uniqueId = historyId + "/" + recipientIndex + "/" + partIndex;

                    Intent sentIntent = new Intent(app, SmsStatusReceiver.class);
                    sentIntent.setAction(SmsStatusReceiver.ACTION_SMS_SENT);
                    sentIntent.setData(Uri.parse("sos-sms://sent/" + uniqueId));
                    sentIntent.putExtra(SmsStatusReceiver.EXTRA_HISTORY_ID, historyId);

                    Intent deliveryIntent = new Intent(app, SmsStatusReceiver.class);
                    deliveryIntent.setAction(SmsStatusReceiver.ACTION_SMS_DELIVERED);
                    deliveryIntent.setData(Uri.parse("sos-sms://delivered/" + uniqueId));

                    int requestCode = historyId * 10000 + recipientIndex * 100 + partIndex;

                    int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        flags |= PendingIntent.FLAG_IMMUTABLE;
                    }

                    sentIntents.add(PendingIntent.getBroadcast(app, requestCode, sentIntent, flags));
                    deliveryIntents.add(PendingIntent.getBroadcast(app, requestCode + 1, deliveryIntent, flags));
                }

                sms.sendMultipartTextMessage(item.phone, null, parts, sentIntents, deliveryIntents);

                // Android accepted the request; it has not necessarily been sent yet.
                accepted[recipientIndex] = true;

            } catch (Exception e) {
                // Submission failed at once: count every part as failed so the record can finish.
                for (int i = 0; i < parts.size(); i++) {
                    recordSmsSentResult(app, historyId, false);
                }
            }
        }
        return accepted;
    }

    private static void maybeAutoCall(Context app, List<Contact> contacts) {
        SharedPreferences p = app.getSharedPreferences("app_prefs", Context.MODE_PRIVATE);
        if (!p.getBoolean(SettingsActivity.KEY_AUTO_CALL, false)) return;
        if (contacts.isEmpty() || !has(app, Manifest.permission.CALL_PHONE)) return;

        try {
            Intent call = new Intent(Intent.ACTION_CALL,
                    Uri.parse("tel:" + contacts.get(0).phone));   // list is sorted primary first
            call.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(call);
        } catch (Exception ignored) {
        }
    }

    private static void startTracking(Context app) {
        if (!has(app, Manifest.permission.ACCESS_FINE_LOCATION)) return;
        try {
            TrackingService.start(app);
        } catch (Exception ignored) {
            // Android may block starting it from the background; the first SMS already went out
        }
    }

    private static boolean has(Context c, String permission) {
        return ContextCompat.checkSelfPermission(c, permission)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static final String TYPE_FALSE_ALARM = "False alarm";

    /** Tells every contact it was a false alarm, stops live tracking and logs it. */

    public static void sendSafeMessage(Context context, Callback callback) {
        final Context app = context.getApplicationContext();

        TrackingService.stop(app);

        AppDatabase.executor.execute(() -> {
            AppDatabase db = AppDatabase.get(app);
            List<Contact> contacts = db.contactDao().getAllNow();

            HistoryEntry entry = new HistoryEntry();
            entry.timestamp = System.currentTimeMillis();
            entry.type = TYPE_FALSE_ALARM;
            entry.status = "SMS requested";
            entry.mapLink = "";

            long generatedId = db.historyDao().insert(entry);
            int historyId = (int) generatedId;

            int reached = sendSms(
                    app,
                    contacts,
                    "FALSE ALARM: I am safe. Please ignore my earlier emergency message. "
                            + "Sorry for the worry.",
                    historyId
            );

            if (reached == 0) {
                db.historyDao().updateStatus(historyId, "SMS failed");
            }

            new Handler(Looper.getMainLooper()).post(() -> {
                if (callback != null) {
                    callback.onDone(reached);
                }
            });
        });
    }


    /** "6 of 8 SMS parts sent, 1 failed, 1 waiting" or "" when nothing was tracked. */
    public static String smsSummary(Context context, int historyId) {
        SharedPreferences prefs =
                context.getApplicationContext().getSharedPreferences(SMS_PREFS, Context.MODE_PRIVATE);
        String prefix = "sms_" + historyId + "_";
        int total = prefs.getInt(prefix + "total", 0);
        if (total <= 0) return "";
        int completed = prefs.getInt(prefix + "completed", 0);
        int failed = prefs.getInt(prefix + "failed", 0);
        int sent = completed - failed;
        int waiting = total - completed;
        StringBuilder sb = new StringBuilder(sent + " of " + total + " SMS parts sent");
        if (failed > 0) sb.append(", ").append(failed).append(" failed");
        if (waiting > 0) sb.append(", ").append(waiting).append(" waiting");
        return sb.toString();
    }

    public static void recordSmsSentResult(
            Context context,
            int historyId,
            boolean successful
    ) {
        Context app = context.getApplicationContext();

        SharedPreferences prefs =
                app.getSharedPreferences(SMS_PREFS, Context.MODE_PRIVATE);

        String prefix = "sms_" + historyId + "_";

        synchronized (SMS_STATUS_LOCK) {

            int total = prefs.getInt(prefix + "total", 0);
            int completed = prefs.getInt(prefix + "completed", 0);
            int failed = prefs.getInt(prefix + "failed", 0);

            if (total <= 0 || completed >= total) {
                return;
            }

            completed++;

            if (!successful) {
                failed++;
            }

            prefs.edit()
                    .putInt(prefix + "completed", completed)
                    .putInt(prefix + "failed", failed)
                    .commit();

            // Wait until every SMS part has reported its result.
            if (completed == total) {

                int successfulParts = total - failed;

                String finalStatus;

                if (failed == 0) {
                    finalStatus = "SMS sent";
                } else if (successfulParts > 0) {
                    finalStatus = "SMS partially sent";
                } else {
                    finalStatus = "SMS failed";
                }

                AppDatabase.executor.execute(() -> {
                    AppDatabase.get(app)
                            .historyDao()
                            .updateStatus(historyId, finalStatus);
                });

                // Android only ACCEPTED the request earlier. Now we know the real result.
                if (failed > 0) {
                    DeliveryAlerts.notifyFailure(app, successfulParts == 0);
                } else {
                    DeliveryAlerts.clear(app);
                }
            }
        }
    }

}