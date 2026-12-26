package com.example.accidentdetection;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.example.accidentdetection.detection.AccidentDetails;
import com.example.accidentdetection.detection.AccidentDetector;
import com.example.accidentdetection.detection.DrivingPolicy;
import com.example.accidentdetection.service.MicrophoneService;
import com.example.accidentdetection.ui.AlertActivity;
import com.example.accidentdetection.ui.MainActivity;
import com.example.accidentdetection.ui.SettingsActivity;
import com.example.accidentdetection.utils.AccidentExtras;
import com.example.accidentdetection.utils.DrivingModeManager;
import com.example.accidentdetection.utils.GpsFilter;
import com.example.accidentdetection.utils.NearbyServicesCache;
import com.example.accidentdetection.utils.SosHelper;

/**
 * Runs in the background and FUSES the sensors:
 * accelerometer + gyroscope + GPS + microphone  ->  AccidentDetector.
 */
public class MonitoringService extends Service implements SensorEventListener, LocationListener {

    private static final String TAG = "MonitoringService";

    public static final String ACTION_START = "com.example.accidentdetection.START";
    public static final String ACTION_STOP = "com.example.accidentdetection.STOP";
    public static final String ACTION_PAUSE = "com.example.accidentdetection.PAUSE";
    public static final String ACTION_UPDATE = "com.example.accidentdetection.UPDATE";
    /** The "I'M OK" button on the alert notification. */
    public static final String ACTION_ALERT_OK = "com.example.accidentdetection.ALERT_OK";
    /** Driving mode: the phone says you are in a vehicle again / you left it. */
    public static final String ACTION_DRIVE_STARTED = "com.example.accidentdetection.DRIVE_STARTED";
    public static final String ACTION_DRIVE_ENDED = "com.example.accidentdetection.DRIVE_ENDED";
    /** Set on ACTION_START when driving mode (not the user) started monitoring. */
    public static final String EXTRA_FROM_DRIVING = "from_driving";

    public static final String EXTRA_SPEED = "speed";
    public static final String EXTRA_LAT = "lat";
    public static final String EXTRA_LNG = "lng";

    /** AlertActivity cancels this notification as soon as it is on screen. */
    public static final int ID_ALERT = 102;

    private static final String CH_MONITOR = "monitoring";
    private static final String CH_ALERT = "accident_alert_v2";   // v2: new channel with alarm sound
    private static final int ID_MONITOR = 101;
    private static final long PAUSE_MS = 60 * 60 * 1000L;
    private static final long FAILSAFE_EXTRA_MS = 8_000L;
    private static final String PREF_PAUSED_UNTIL = "monitoring_paused_until";

    public static volatile boolean running = false;

    private boolean stopRequestedByUser = false;
    private SensorManager sensorManager;
    private LocationManager locationManager;
    private PowerManager.WakeLock wakeLock;
    private AccidentDetector detector;
    private boolean demoMode = false;

    private volatile long pausedUntil = 0L;
    private long lastBroadcast = 0L;
    private long lastSoundBurstPassed = -1L;

    // Alert that was raised but whose screen has not taken over yet (0 = none)
    private long alertTriggeredAt = 0L;
    private long lastAlertAt = 0L;
    private AccidentDetails pendingDetails;      // what the sensors saw, for the fail-safe

    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable pauseEndRunnable = () -> {
        pausedUntil = 0L;
        prefs().edit().remove(PREF_PAUSED_UNTIL).apply();
        updateNotification();
    };

    private final Runnable failsafeRunnable = this::runFailsafe;
    private final Runnable driveEndRunnable = this::onDriveEndGraceOver;

    // Keep a strong reference: SharedPreferences only holds listeners weakly.
    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener =
            (sharedPreferences, key) -> {
                if (SettingsActivity.KEY_SENSITIVITY.equals(key)
                        || SettingsActivity.KEY_DEMO.equals(key)) {
                    createDetector();          // new sensitivity / demo mode applies at once
                    updateNotification();
                }
            };

    private SharedPreferences prefs() {
        return getSharedPreferences("app_prefs", MODE_PRIVATE);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannels();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;

        if (ACTION_ALERT_OK.equals(action)) {
            cancelPendingAlert();
            if (!running) {
                stopSelf(startId);
                return START_NOT_STICKY;
            }
            return START_STICKY;
        }

        if (ACTION_DRIVE_STARTED.equals(action)) {
            handler.removeCallbacks(driveEndRunnable);       // you are driving again
            if (!running) {
                stopSelf(startId);
                return START_NOT_STICKY;
            }
            return START_STICKY;
        }

        if (ACTION_DRIVE_ENDED.equals(action)) {
            if (!running) {
                stopSelf(startId);
                return START_NOT_STICKY;
            }
            if (prefs().getBoolean(DrivingModeManager.KEY_DRIVING_STARTED, false)) {
                handler.removeCallbacks(driveEndRunnable);
                handler.postDelayed(driveEndRunnable, DrivingPolicy.END_GRACE_MS);
            }
            return START_STICKY;
        }

        if (ACTION_STOP.equals(action)) {
            stopRequestedByUser = true;
            handler.removeCallbacks(pauseEndRunnable);
            handler.removeCallbacks(driveEndRunnable);
            prefs().edit().remove(DrivingModeManager.KEY_DRIVING_STARTED).apply();
            pausedUntil = 0L;

            prefs().edit()
                    .putBoolean("monitoring_enabled", false)
                    .remove(PREF_PAUSED_UNTIL)
                    .apply();

            stopMicrophoneService();
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        if (ACTION_PAUSE.equals(action)) {
            handler.removeCallbacks(pauseEndRunnable);

            prefs().edit()
                    .putLong(PREF_PAUSED_UNTIL, System.currentTimeMillis() + PAUSE_MS)
                    .apply();

            pausedUntil = SystemClock.elapsedRealtime() + PAUSE_MS;
            stopMicrophoneService();
            updateNotification();
            handler.postDelayed(pauseEndRunnable, PAUSE_MS);
            return START_STICKY;
        }

        if (intent != null && ACTION_START.equals(action)) {
            // Remember WHO started monitoring: only a driving-mode start may be undone by it.
            prefs().edit().putBoolean(DrivingModeManager.KEY_DRIVING_STARTED,
                    intent.getBooleanExtra(EXTRA_FROM_DRIVING, false)).apply();
            handler.removeCallbacks(driveEndRunnable);
        }

        if (!running) {
            startMonitoring();
        }
        return START_STICKY;
    }

    /**
     * Ten minutes after you left the vehicle: stop, but only if driving mode started this run
     * and there was no alert lately. After a crash the vehicle stops too, so a recent alert
     * must never be followed by an automatic switch-off.
     */
    private void onDriveEndGraceOver() {
        long sinceAlert = lastAlertAt == 0L ? -1L : SystemClock.elapsedRealtime() - lastAlertAt;
        DrivingPolicy.Decision decision = DrivingPolicy.afterGrace(
                running,
                prefs().getBoolean(DrivingModeManager.KEY_DRIVING_STARTED, false),
                alertTriggeredAt != 0L || AlertActivity.isShowing,
                sinceAlert);

        if (decision == DrivingPolicy.Decision.DO_NOTHING) return;
        if (decision == DrivingPolicy.Decision.WAIT) {
            handler.postDelayed(driveEndRunnable, DrivingPolicy.RECHECK_MS);     // look again later
            return;
        }

        Log.i(TAG, "Driving ended: stopping the monitoring that driving mode started");
        stopRequestedByUser = true;             // onDestroy then clears "monitoring_enabled"
        prefs().edit()
                .putBoolean("monitoring_enabled", false)
                .remove(DrivingModeManager.KEY_DRIVING_STARTED)
                .remove(PREF_PAUSED_UNTIL)
                .apply();
        stopMicrophoneService();
        stopSelf();
    }

    private void restorePauseState() {
        long pauseEndWallClock = prefs().getLong(PREF_PAUSED_UNTIL, 0L);
        long remaining = pauseEndWallClock - System.currentTimeMillis();

        handler.removeCallbacks(pauseEndRunnable);

        if (remaining > 0L) {
            pausedUntil = SystemClock.elapsedRealtime() + remaining;
            handler.postDelayed(pauseEndRunnable, remaining);
        } else {
            pausedUntil = 0L;
            prefs().edit().remove(PREF_PAUSED_UNTIL).apply();
        }
    }

    private void startMonitoring() {
        restorePauseState();

        try {
            Notification notification = buildNotification();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(ID_MONITOR, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            } else {
                startForeground(ID_MONITOR, notification);
            }
        } catch (RuntimeException e) {
            // Android refused a background start (e.g. no "allow all the time" location).
            Log.e(TAG, "Could not start as a foreground service", e);
            stopSelf();
            return;
        }
        running = true;

        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        if (powerManager != null) {
            wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "accident:monitor");
            wakeLock.acquire();
        }

        createDetector();
        prefs().registerOnSharedPreferenceChangeListener(prefsListener);

        sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensorManager != null) {
            Sensor accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (accelerometer != null) {
                sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME);
            }
            Sensor gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
            if (gyroscope != null) {
                sensorManager.registerListener(this, gyroscope, SensorManager.SENSOR_DELAY_GAME);
            }
        }

        boolean fineGranted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED;

        boolean coarseGranted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED;

        if (fineGranted || coarseGranted) {

            locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);

            if (locationManager != null) {

                if (fineGranted) {
                    requestLocationProvider(LocationManager.GPS_PROVIDER);
                }

                if (coarseGranted) {
                    requestLocationProvider(LocationManager.NETWORK_PROVIDER);
                }
            }

        } else {
            Log.w(TAG, "Location permission not granted");
        }

        updateNotification();
    }

    /** (Re)builds the detector from the current Settings. */
    private void createDetector() {
        int sensitivity = prefs().getInt(SettingsActivity.KEY_SENSITIVITY, 1);
        demoMode = prefs().getBoolean(SettingsActivity.KEY_DEMO, false);
        lastSoundBurstPassed = -1L;

        detector = new AccidentDetector(sensitivity, !demoMode, new AccidentDetector.Listener() {
            @Override
            public void onAccident(AccidentDetector.Result result) {
                Log.i(TAG, "ACCIDENT: " + result.summary);
                triggerAlert(result);
            }

            @Override
            public void onRejected(String reason) {
                Log.d(TAG, reason);       // read this in Logcat (filter: MonitoringService) to tune
            }
        });
    }

    // ------------------------------------------------------------------
    // Sensor fusion inputs
    // ------------------------------------------------------------------

    @Override
    public void onSensorChanged(SensorEvent event) {
        AccidentDetector d = detector;
        if (d == null || event.values == null || event.values.length < 3) return;

        long now = SystemClock.elapsedRealtime();
        if (now < pausedUntil) return;

        int type = event.sensor.getType();
        if (type == Sensor.TYPE_ACCELEROMETER) {
            passSoundBurst(d);
            d.onAccelerometer(event.values[0], event.values[1], event.values[2], now);
        } else if (type == Sensor.TYPE_GYROSCOPE) {
            d.onGyroscope(event.values[0], event.values[1], event.values[2], now);
        }
    }

    /** Tells the detector about a NEW microphone burst (only once per burst). */
    private void passSoundBurst(AccidentDetector d) {
        long burstTime = MicrophoneService.latestSoundBurstTimeMs;
        if (burstTime >= 0 && burstTime != lastSoundBurstPassed) {
            lastSoundBurstPassed = burstTime;
            d.onSoundBurst(burstTime, MicrophoneService.latestSoundBurstDbAbove);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    @Override
    public void onLocationChanged(Location location) {
        // Keeps the nearest hospital / police answer ready for the SMS (cheap: it checks once a minute)
        NearbyServicesCache.refreshIfNeeded(getApplicationContext(), location);

        long now = SystemClock.elapsedRealtime();
        float kmh = GpsFilter.speedKmh(location);     // -1 = not trustworthy

        if (kmh >= 0 && detector != null && now >= pausedUntil) {
            detector.onSpeed(kmh, now);
        }

        if (now - lastBroadcast >= 1000) {
            lastBroadcast = now;
            Intent update = new Intent(ACTION_UPDATE);
            update.setPackage(getPackageName());
            update.putExtra(EXTRA_SPEED, (double) kmh);
            update.putExtra(EXTRA_LAT, location.getLatitude());
            update.putExtra(EXTRA_LNG, location.getLongitude());
            sendBroadcast(update);
        }
    }

    // Required on Android 10 and older, where this method is not optional.
    @SuppressWarnings("deprecation")
    @Override
    public void onStatusChanged(String provider, int status, Bundle extras) {
    }

    @Override
    public void onProviderEnabled(String provider) {
    }

    @Override
    public void onProviderDisabled(String provider) {
    }

    // ------------------------------------------------------------------
    // Alert
    // ------------------------------------------------------------------

    private Intent buildAlertIntent(String type, String summary, AccidentDetails details) {
        Intent intent = new Intent(this, AlertActivity.class);
        intent.putExtra(AlertActivity.EXTRA_TYPE, type);
        intent.putExtra(AlertActivity.EXTRA_SUMMARY, summary);
        AccidentExtras.write(intent, details);          // so the alert screen can estimate severity
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return intent;
    }

    private void triggerAlert(AccidentDetector.Result result) {
        if (AlertActivity.isShowing || alertTriggeredAt != 0L) return;

        final String type = demoMode ? SosHelper.TYPE_TEST : SosHelper.TYPE_AUTO;
        alertTriggeredAt = SystemClock.elapsedRealtime();
        lastAlertAt = alertTriggeredAt;

        pendingDetails = AccidentDetails.from(result);
        Intent alertIntent = buildAlertIntent(type, result.summary, pendingDetails);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

        PendingIntent open = PendingIntent.getActivity(this, 10, alertIntent, flags);
        PendingIntent ok = PendingIntent.getService(this, 11,
                new Intent(this, MonitoringService.class).setAction(ACTION_ALERT_OK), flags);

        int seconds = prefs().getInt(SettingsActivity.KEY_COUNTDOWN, 30);

        Notification notification = new NotificationCompat.Builder(this, CH_ALERT)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(demoMode ? "TEST: accident detected" : "Possible accident detected")
                .setContentText("Are you OK? Your contacts are alerted in " + seconds + " s")
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setFullScreenIntent(open, true)
                .setContentIntent(open)
                .addAction(0, "I'M OK", ok)
                .setOngoing(true)
                .build();
        notification.flags |= Notification.FLAG_INSISTENT;      // keeps ringing until answered

        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(ID_ALERT, notification);

        // Works when the app is in the foreground. In the background Android blocks it,
        // and the full-screen notification above is what opens the screen.
        try {
            startActivity(alertIntent);
        } catch (Exception ignored) {
        }

        // FAIL-SAFE: if the screen never opens (phone unlocked and in use, or the user
        // is unconscious and nothing was tapped), the countdown still has to end.
        handler.removeCallbacks(failsafeRunnable);
        handler.postDelayed(failsafeRunnable, seconds * 1000L + FAILSAFE_EXTRA_MS);
    }

    /** The countdown ended and the alert screen never took over. */
    private void runFailsafe() {
        long triggered = alertTriggeredAt;
        if (triggered == 0L) return;
        alertTriggeredAt = 0L;
        cancelAlertNotification();

        if (AlertActivity.lastShownAt >= triggered) return;     // the screen handled it

        Log.w(TAG, "Alert screen never opened: running the fail-safe");
        if (demoMode) {
            SosHelper.logHistory(this, SosHelper.TYPE_TEST, "Test: alert screen did not open", "");
            return;
        }

        SosHelper.sendSos(getApplicationContext(), SosHelper.TYPE_AUTO, pendingDetails, true, reached -> {
            NotificationManager manager =
                    (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager == null) return;
            PendingIntent open = PendingIntent.getActivity(this, 12,
                    new Intent(this, MainActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            manager.notify(ID_ALERT, new NotificationCompat.Builder(this, CH_MONITOR)
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setContentTitle(reached > 0 ? "Emergency message sent" : "Could not send the alert")
                    .setContentText(reached > 0
                            ? "Your contacts were texted. Open the app if you are safe."
                            : "No SMS could be sent. Call 112 now.")
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build());
        });
    }

    /** "I'M OK" tapped on the notification while the alert screen is not showing. */
    private void cancelPendingAlert() {
        if (AlertActivity.isShowing) return;     // the screen has its own I'M OK button
        if (alertTriggeredAt == 0L) return;

        alertTriggeredAt = 0L;
        handler.removeCallbacks(failsafeRunnable);
        cancelAlertNotification();
        SosHelper.logHistory(this, demoMode ? SosHelper.TYPE_TEST : SosHelper.TYPE_AUTO,
                "Cancelled from notification", "");
    }

    private void cancelAlertNotification() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.cancel(ID_ALERT);
    }

    // ------------------------------------------------------------------
    // Notifications
    // ------------------------------------------------------------------

    private void createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;

        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) return;

        manager.deleteNotificationChannel("accident_alert");       // old silent version

        manager.createNotificationChannel(new NotificationChannel(
                CH_MONITOR, "Monitoring", NotificationManager.IMPORTANCE_LOW));

        NotificationChannel alert = new NotificationChannel(
                CH_ALERT, "Accident alerts", NotificationManager.IMPORTANCE_HIGH);
        alert.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        alert.enableVibration(true);
        alert.setVibrationPattern(new long[]{0, 700, 400, 700, 400});
        Uri alarm = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        if (alarm != null) {
            alert.setSound(alarm, new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
        }
        manager.createNotificationChannel(alert);
    }

    private Notification buildNotification() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), flags);
        PendingIntent pause = PendingIntent.getService(this, 1,
                new Intent(this, MonitoringService.class).setAction(ACTION_PAUSE), flags);
        PendingIntent stop = PendingIntent.getService(this, 2,
                new Intent(this, MonitoringService.class).setAction(ACTION_STOP), flags);

        boolean paused = SystemClock.elapsedRealtime() < pausedUntil;
        String title;
        String content;

        if (paused) {
            title = "Monitoring paused (1 hour)";
            content = "Sensor processing is paused; microphone recording is stopped";
        } else if (demoMode) {
            title = "Accident monitoring: DEMO MODE";
            content = "A detection opens a TEST alert and sends nothing";
        } else {
            title = prefs().getBoolean(DrivingModeManager.KEY_DRIVING_STARTED, false)
                    ? "Accident monitoring active (driving mode)" : "Accident monitoring active";
            content = MicrophoneService.recordingActive
                    ? "Motion, rotation, GPS and sound analysis are active"
                    : "Motion, rotation and GPS active; open the app and toggle OFF/ON for sound analysis";
        }

        return new NotificationCompat.Builder(this, CH_MONITOR)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle(title)
                .setContentText(content)
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(0, "Pause 1 h", pause)
                .addAction(0, "Stop", stop)
                .build();
    }

    private void updateNotification() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null && running) manager.notify(ID_MONITOR, buildNotification());
    }

    private void stopMicrophoneService() {
        stopService(new Intent(this, MicrophoneService.class));
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        prefs().unregisterOnSharedPreferenceChangeListener(prefsListener);
        stopMicrophoneService();

        if (sensorManager != null) sensorManager.unregisterListener(this);
        if (locationManager != null) {
            try {
                locationManager.removeUpdates(this);
            } catch (SecurityException ignored) {
            }
        }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();

        if (stopRequestedByUser) {
            prefs().edit()
                    .putBoolean("monitoring_enabled", false)
                    .remove(PREF_PAUSED_UNTIL)
                    .apply();
        }

        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
    private void requestLocationProvider(String provider) {
        try {
            if (locationManager != null
                    && locationManager.isProviderEnabled(provider)) {

                locationManager.requestLocationUpdates(
                        provider,
                        1000,
                        0,
                        this,
                        Looper.getMainLooper()
                );

                Log.i(TAG, "Location updates requested from: " + provider);
            } else {
                Log.w(TAG, "Provider unavailable or disabled: " + provider);
            }

        } catch (SecurityException | IllegalArgumentException e) {
            Log.e(TAG, "Failed to request provider: " + provider, e);
        }
    }

}
