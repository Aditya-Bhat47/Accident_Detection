package com.example.accidentdetection.utils;

import android.Manifest;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.telephony.TelephonyManager;

import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.example.accidentdetection.ui.ContactsActivity;
import com.example.accidentdetection.ui.ProfileActivity;

import java.util.ArrayList;
import java.util.List;

/**
 * "Is this phone ready to protect me?" Most real failures are not bugs: the SIM is missing, GPS is
 * off, or the phone's battery saver is killing the app. This lists every such condition.
 */
public final class ReadinessChecker {

    private ReadinessChecker() { }

    /** REQUIRED: the alert cannot work without it. RECOMMENDED: it works worse. OPTIONAL: a bonus. */
    public enum Level { REQUIRED, RECOMMENDED, OPTIONAL }

    public static final class Check {
        public final String title;
        public final String detail;        // what is wrong, or why it matters
        public final Level level;
        public final boolean ok;
        public final Intent fix;           // where to fix it, or null
        public final String fixLabel;

        Check(String title, String detail, Level level, boolean ok, Intent fix, String fixLabel) {
            this.title = title;
            this.detail = detail;
            this.level = level;
            this.ok = ok;
            this.fix = fix;
            this.fixLabel = fixLabel;
        }
    }

    public static int problems(List<Check> checks, Level level) {
        int n = 0;
        for (Check c : checks) if (!c.ok && c.level == level) n++;
        return n;
    }

    /**
     * @param contactCount number of saved emergency contacts, or -1 when not known
     *                     (the contacts check is then left out)
     */
    public static List<Check> run(Context context, int contactCount) {
        final Context app = context.getApplicationContext();
        final String pkg = app.getPackageName();
        final Intent appSettings = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", pkg, null));

        List<Check> list = new ArrayList<>();

        // ---------- REQUIRED ----------
        if (contactCount >= 0) {
            list.add(new Check("Emergency contact",
                    contactCount > 0 ? contactCount + " saved" : "Add at least one person to alert",
                    Level.REQUIRED, contactCount > 0, new Intent(app, ContactsActivity.class), "ADD"));
        }

        boolean profileOk = ProfileGate.isComplete(app);
        Intent profileIntent = new Intent(app, ProfileActivity.class);
        profileIntent.putExtra(ProfileActivity.EXTRA_FROM_GATE, true);
        list.add(new Check("Profile (name and blood group)",
                profileOk ? "Complete" : "Add " + ProfileGate.missing(app),
                Level.REQUIRED, profileOk, profileIntent, "OPEN"));

        boolean smsOk = granted(app, Manifest.permission.SEND_SMS);
        list.add(new Check("SMS permission",
                smsOk ? "Allowed" : "The app cannot send the emergency message",
                Level.REQUIRED, smsOk, appSettings, "ALLOW"));

        boolean telephony = app.getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY);
        TelephonyManager tm = (TelephonyManager) app.getSystemService(Context.TELEPHONY_SERVICE);
        boolean simReady = telephony && tm != null && tm.getSimState() == TelephonyManager.SIM_STATE_READY;
        list.add(new Check("SIM card",
                simReady ? "Ready"
                        : (telephony ? "No usable SIM card found" : "This device cannot send SMS"),
                Level.REQUIRED, simReady, new Intent(Settings.ACTION_WIRELESS_SETTINGS), "OPEN"));

        boolean airplane = Settings.Global.getInt(app.getContentResolver(),
                Settings.Global.AIRPLANE_MODE_ON, 0) != 0;
        list.add(new Check("Airplane mode",
                airplane ? "ON: no SMS can be sent" : "Off",
                Level.REQUIRED, !airplane, new Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS), "OPEN"));

        boolean locationOk = granted(app, Manifest.permission.ACCESS_FINE_LOCATION);
        list.add(new Check("Location permission",
                locationOk ? "Allowed" : "Needed to find you and measure speed",
                Level.REQUIRED, locationOk, appSettings, "ALLOW"));

        LocationManager lm = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
        boolean gpsOn = lm != null && lm.isProviderEnabled(LocationManager.GPS_PROVIDER);
        list.add(new Check("GPS",
                gpsOn ? "On" : "Turn Location on in the phone settings",
                Level.REQUIRED, gpsOn, new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), "OPEN"));

        boolean notificationsOk = NotificationManagerCompat.from(app).areNotificationsEnabled();
        Intent notificationSettings = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, pkg);
        list.add(new Check("Notifications",
                notificationsOk ? "Allowed" : "Blocked: the alert alarm and the monitoring notice need them",
                Level.REQUIRED, notificationsOk, notificationSettings, "ALLOW"));

        // ---------- RECOMMENDED ----------
        boolean background = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                || granted(app, Manifest.permission.ACCESS_BACKGROUND_LOCATION);
        list.add(new Check("Location: allow all the time",
                background ? "Allowed" : "Needed to start monitoring in the background (driving mode, reboot)",
                Level.RECOMMENDED, background, appSettings, "OPEN"));

        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        boolean batteryOk = pm != null && pm.isIgnoringBatteryOptimizations(pkg);
        list.add(new Check("Battery: not restricted",
                batteryOk ? "Unrestricted" : "Battery saver may stop monitoring when the screen is off",
                Level.RECOMMENDED, batteryOk,
                new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + pkg)),
                "FIX"));

        boolean fullScreenOk = true;
        Intent fullScreenIntent = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            fullScreenOk = nm != null && nm.canUseFullScreenIntent();
            fullScreenIntent = new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                    Uri.parse("package:" + pkg));
        }
        list.add(new Check("Full-screen alert",
                fullScreenOk ? "Allowed" : "The alert screen may not open over the lock screen",
                Level.RECOMMENDED, fullScreenOk, fullScreenIntent, "ALLOW"));

        if (DrivingModeManager.isEnabled(app)) {
            boolean activityOk = DrivingModeManager.hasPermission(app);
            list.add(new Check("Physical activity (driving mode)",
                    activityOk ? "Allowed" : "Driving mode cannot notice that you are in a vehicle",
                    Level.RECOMMENDED, activityOk, appSettings, "ALLOW"));
        }

        // ---------- OPTIONAL ----------
        boolean micOk = granted(app, Manifest.permission.RECORD_AUDIO);
        list.add(new Check("Microphone (sound analysis)",
                micOk ? "Allowed" : "Optional: helps tell a crash from a dropped phone",
                Level.OPTIONAL, micOk, appSettings, "ALLOW"));

        boolean online = isOnline(app);
        list.add(new Check("Internet",
                online ? "Connected" : "Not connected: the map and nearest hospital list cannot update",
                Level.OPTIONAL, online, new Intent(Settings.ACTION_WIRELESS_SETTINGS), "OPEN"));

        return list;
    }

    private static boolean granted(Context c, String permission) {
        return ContextCompat.checkSelfPermission(c, permission) == PackageManager.PERMISSION_GRANTED;
    }

    private static boolean isOnline(Context c) {
        ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        Network network = cm.getActiveNetwork();
        if (network == null) return false;
        NetworkCapabilities caps = cm.getNetworkCapabilities(network);
        return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }
}
