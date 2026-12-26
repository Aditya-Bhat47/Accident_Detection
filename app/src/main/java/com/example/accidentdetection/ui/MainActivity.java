package com.example.accidentdetection.ui;

import android.annotation.SuppressLint;
import android.Manifest;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.accidentdetection.MonitoringService;
import com.example.accidentdetection.R;
import com.example.accidentdetection.database.AppDatabase;
import com.example.accidentdetection.service.MicrophoneService;
import com.example.accidentdetection.utils.AppConfig;
import com.example.accidentdetection.utils.BottomNavHelper;
import com.example.accidentdetection.utils.DrivingModeManager;
import com.example.accidentdetection.utils.NearbyServicesCache;
import com.example.accidentdetection.utils.ProfileGate;
import com.example.accidentdetection.utils.ReadinessChecker;
import com.example.accidentdetection.utils.SessionManager;
import com.example.accidentdetection.utils.SosHelper;
import com.google.android.gms.location.LocationServices;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.switchmaterial.SwitchMaterial;

import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private static final int GREEN = Color.parseColor("#2E7D32");
    private static final int GREY = Color.parseColor("#9E9E9E");

    private MaterialCardView cardStatus;
    private TextView tvStatusTitle;
    private TextView tvStatusSub;
    private TextView tvSpeed;
    private TextView tvLocation;
    private TextView tvContactCount;
    private SwitchMaterial switchMonitoring;
    private BottomNavigationView bottomNav;

    private SharedPreferences prefs;
    private SessionManager session;
    private int contactCount = 0;

    // Quick help card
    private MaterialButton btnQuickHospital, btnQuickPolice;
    private TextView tvQuickHint;
    private TextView tvReadiness;
    private final Handler quickHandler = new Handler(Looper.getMainLooper());
    private final Runnable quickRefresh = this::refreshQuickHelp;
    private boolean microphoneActive = false;
    private boolean receiversRegistered = false;

    private ActivityResultLauncher<String> microphonePermissionLauncher;

    private ActivityResultLauncher<String[]> locationPermissionLauncher;

    private final CompoundButton.OnCheckedChangeListener monitoringListener =
            (button, isChecked) -> {

                if (!isChecked) {
                    microphoneActive = false;
                    updateStatusUi(false);
                    setMonitoring(false);
                    return;
                }

                // Monitoring needs the person's details first: a real name and a blood group.
                String missing = ProfileGate.missing(this);
                if (!missing.isEmpty()) {
                    button.setChecked(false);
                    ProfileGate.showDialog(this, missing);
                    return;
                }

                if (contactCount == 0) {
                    button.setChecked(false);

                    Toast.makeText(
                            this,
                            "Add an emergency contact first",
                            Toast.LENGTH_LONG
                    ).show();

                    return;
                }

                // First check location permission.
                if (!isLocationPermissionGranted()) {
                    locationPermissionLauncher.launch(new String[]{
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                    });
                    return;
                }

                // Location permission is available.
                // Now check microphone permission.
                continueAfterLocationPermission();
            };

    private final BroadcastReceiver liveReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            double speed = intent.getDoubleExtra(MonitoringService.EXTRA_SPEED, -1);
            tvSpeed.setText(speed < 0
                    ? "-- km/h"
                    : String.format(Locale.US, "%.0f km/h", speed));

            tvLocation.setText(String.format(
                    Locale.US,
                    "%.5f, %.5f",
                    intent.getDoubleExtra(MonitoringService.EXTRA_LAT, 0),
                    intent.getDoubleExtra(MonitoringService.EXTRA_LNG, 0)
            ));
        }
    };

    private final BroadcastReceiver microphoneStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            microphoneActive = intent.getBooleanExtra(
                    MicrophoneService.EXTRA_ACTIVE,
                    false
            );
            updateMonitoringSubtitle();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (view, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPadding(
                    systemBars.left,
                    systemBars.top,
                    systemBars.right,
                    systemBars.bottom
            );
            return insets;
        });

        prefs = getSharedPreferences("app_prefs", MODE_PRIVATE);
        session = new SessionManager(this);

        TextView tvGreeting = findViewById(R.id.tvGreeting);
        TextView tvLogout = findViewById(R.id.tvLogout);
        cardStatus = findViewById(R.id.cardStatus);
        tvStatusTitle = findViewById(R.id.tvStatusTitle);
        tvStatusSub = findViewById(R.id.tvStatusSub);
        tvSpeed = findViewById(R.id.tvSpeed);
        tvLocation = findViewById(R.id.tvLocation);
        tvContactCount = findViewById(R.id.tvContactCount);
        switchMonitoring = findViewById(R.id.switchMonitoring);
        MaterialButton btnSos = findViewById(R.id.btnSos);
        bottomNav = findViewById(R.id.bottomNav);

        tvGreeting.setText("Hello, " + session.getUserName());

        // Register the permission launcher unconditionally during Activity creation.
        microphonePermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                isGranted -> {
                    if (isGranted) {
                        enableMonitoring(true);
                    } else {
                        enableMonitoring(false);
                        Toast.makeText(
                                this,
                                "Microphone permission denied. Sensor and GPS monitoring will continue without sound detection.",
                                Toast.LENGTH_LONG
                        ).show();
                    }
                }
        );

        locationPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(),
                permissions -> {
                    if (isLocationPermissionGranted()) {
                        continueAfterLocationPermission();
                    } else {
                        setMonitoringSwitchChecked(false);
                        updateStatusUi(false);

                        Toast.makeText(
                                this,
                                "Location permission is required for accident location and GPS monitoring.",
                                Toast.LENGTH_LONG
                        ).show();
                    }
                }
        );

        boolean monitoringEnabled = prefs.getBoolean("monitoring_enabled", false)
                && MonitoringService.running;
        microphoneActive = monitoringEnabled && MicrophoneService.recordingActive;
        setMonitoringSwitchChecked(monitoringEnabled);
        updateStatusUi(monitoringEnabled);
        updateMonitoringSubtitle();
        switchMonitoring.setOnCheckedChangeListener(monitoringListener);

        AppDatabase.get(this).contactDao().count().observe(this, count -> {
            contactCount = count;
            tvContactCount.setText(count + " saved");

            if (count == 0 && switchMonitoring.isChecked()) {
                switchMonitoring.setChecked(false);
                Toast.makeText(
                        this,
                        "Monitoring turned off: no emergency contacts",
                        Toast.LENGTH_LONG
                ).show();
            }
        });

        setupHoldToSos(btnSos);
        tvLogout.setOnClickListener(view -> confirmLogout());
        findViewById(R.id.btnNearby).setOnClickListener(view ->
                startActivity(new Intent(this, NearbyHelpActivity.class)));
        BottomNavHelper.setup(this, bottomNav, R.id.nav_home);

        // ----- quick help card -----
        btnQuickHospital = findViewById(R.id.btnQuickHospital);
        btnQuickPolice = findViewById(R.id.btnQuickPolice);
        tvQuickHint = findViewById(R.id.tvQuickHint);
        tvReadiness = findViewById(R.id.tvReadiness);
        findViewById(R.id.btnReadiness).setOnClickListener(view ->
                startActivity(new Intent(this, ReadinessActivity.class)));
        findViewById(R.id.btnCall112Home).setOnClickListener(view ->
                startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:112"))));

        // keeps "start monitoring when I start driving" registered (see Settings)
        DrivingModeManager.sync(this);
    }

    private void setMonitoringSwitchChecked(boolean checked) {
        switchMonitoring.setOnCheckedChangeListener(null);
        switchMonitoring.setChecked(checked);
        switchMonitoring.setOnCheckedChangeListener(monitoringListener);
    }

    private boolean isMicrophonePermissionGranted() {
        return ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED;
    }

    private void updateStatusUi(boolean on) {
        cardStatus.setCardBackgroundColor(on ? GREEN : GREY);
        tvStatusTitle.setText(on ? "Monitoring is ON" : "Monitoring is OFF");

        if (on) {
            updateMonitoringSubtitle();
        } else {
            String missing = ProfileGate.missing(this);
            tvStatusSub.setText(missing.isEmpty()
                    ? "Turn on to detect accidents"
                    : "First add " + missing + " in Profile");
            tvSpeed.setText("-- km/h");
            tvLocation.setText("--");
        }
    }

    private void updateMonitoringSubtitle() {
        if (switchMonitoring == null || tvStatusSub == null || !switchMonitoring.isChecked()) {
            return;
        }

        if (!isMicrophonePermissionGranted()) {
            tvStatusSub.setText("Sensor and GPS monitoring active; microphone permission not granted");
        } else if (microphoneActive) {
            tvStatusSub.setText("Sensor, GPS and sound analysis active");
        } else {
            tvStatusSub.setText(
                    "Sensor and GPS active; sound analysis is off. Toggle monitoring OFF and ON to restart it."
            );
        }
    }

    private void enableMonitoring(boolean microphoneGranted) {
        // Keep the switch ON even if the permission dialog caused an Activity resume meanwhile.
        setMonitoringSwitchChecked(true);

        prefs.edit()
                .putBoolean("microphone_permission_granted", microphoneGranted)
                .apply();

        microphoneActive = false;
        updateStatusUi(true);
        setMonitoring(true);
    }

    // ---------- Monitoring service control ----------

    private void setMonitoring(boolean on) {
        prefs.edit()
                .putBoolean("monitoring_enabled", on)
                .apply();

        Intent monitoringIntent = new Intent(this, MonitoringService.class);

        if (on) {
            monitoringIntent.setAction(MonitoringService.ACTION_START);
            ContextCompat.startForegroundService(this, monitoringIntent);

            boolean microphoneGranted = prefs.getBoolean(
                    "microphone_permission_granted",
                    false
            ) && isMicrophonePermissionGranted();

            if (microphoneGranted) {
                Intent microphoneIntent = new Intent(this, MicrophoneService.class);
                microphoneIntent.setAction(MicrophoneService.ACTION_START);

                try {
                    ContextCompat.startForegroundService(this, microphoneIntent);
                } catch (SecurityException | IllegalStateException e) {
                    microphoneActive = false;
                    updateMonitoringSubtitle();
                    Toast.makeText(
                            this,
                            "Sound analysis could not start. Sensor and GPS monitoring will continue.",
                            Toast.LENGTH_LONG
                    ).show();
                }
            } else {
                microphoneActive = false;
                Intent microphoneIntent = new Intent(this, MicrophoneService.class);
                stopService(microphoneIntent);
                updateMonitoringSubtitle();
            }

            checkFullScreenIntent();
            askBatteryOptimization();

        } else {
            prefs.edit()
                    .putBoolean("microphone_permission_granted", false)
                    .apply();

            microphoneActive = false;
            monitoringIntent.setAction(MonitoringService.ACTION_STOP);
            startService(monitoringIntent);

            Intent microphoneIntent = new Intent(this, MicrophoneService.class);
            stopService(microphoneIntent);
        }
    }

    private void checkFullScreenIntent() {
        if (Build.VERSION.SDK_INT >= 34) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null && !manager.canUseFullScreenIntent()) {
                new AlertDialog.Builder(this)
                        .setTitle("Allow full-screen alerts")
                        .setMessage("Needed so the alert shows over the lock screen.")
                        .setPositiveButton("Open settings", (dialog, which) -> startActivity(
                                new Intent(
                                        Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                        Uri.parse("package:" + getPackageName())
                                )
                        ))
                        .setNegativeButton("Later", null)
                        .show();
            }
        }
    }

    private void askBatteryOptimization() {
        if (prefs.getBoolean("battery_prompt_shown", false)) return;   // ask once, not every time
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        if (powerManager != null
                && !powerManager.isIgnoringBatteryOptimizations(getPackageName())) {
            prefs.edit().putBoolean("battery_prompt_shown", true).apply();
            try {
                startActivity(new Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName())
                ));
            } catch (Exception ignored) {
                // Some devices do not expose this settings screen.
            }
        }
    }

    // ---------- Hold-to-SOS ----------

    @SuppressLint("ClickableViewAccessibility")
    private void setupHoldToSos(MaterialButton button) {
        final long holdMs = 3000;
        button.setOnTouchListener(new View.OnTouchListener() {
            private CountDownTimer timer;

            @Override
            public boolean onTouch(View view, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        timer = new CountDownTimer(holdMs, 100) {
                            @Override
                            public void onTick(long remaining) {
                                button.setText(String.valueOf((remaining + 999) / 1000));
                            }

                            @Override
                            public void onFinish() {
                                button.setText("SOS");
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);

                                if (contactCount == 0) {
                                    Toast.makeText(
                                            MainActivity.this,
                                            "Add an emergency contact first, or call 112",
                                            Toast.LENGTH_LONG
                                    ).show();
                                    return;
                                }

                                Intent intent = new Intent(MainActivity.this, AlertActivity.class);
                                intent.putExtra(AlertActivity.EXTRA_TYPE, SosHelper.TYPE_MANUAL);
                                startActivity(intent);
                            }
                        }.start();
                        return true;

                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (timer != null) {
                            timer.cancel();
                            timer = null;
                        }
                        button.setText("SOS");
                        return true;
                }
                return false;
            }
        });
    }

    // ---------- Logout ----------

    private void confirmLogout() {
        new AlertDialog.Builder(this)
                .setTitle(AppConfig.REQUIRE_LOGIN ? "Log out?" : "Exit current session?")
                .setMessage("Monitoring will be switched off.")
                .setPositiveButton("Continue", (dialog, which) -> {
                    session.logout();
                    setMonitoring(false);      // do not keep monitoring for a signed-out user
                    Intent intent = new Intent(this,
                            AppConfig.REQUIRE_LOGIN ? LoginPage.class : PermissionActivity.class);
                    intent.setFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK
                    );
                    startActivity(intent);
                    finish();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ---------- Lifecycle ----------

    @Override
    protected void onStart() {
        super.onStart();

        ContextCompat.registerReceiver(
                this,
                liveReceiver,
                new IntentFilter(MonitoringService.ACTION_UPDATE),
                ContextCompat.RECEIVER_NOT_EXPORTED
        );
        ContextCompat.registerReceiver(
                this,
                microphoneStateReceiver,
                new IntentFilter(MicrophoneService.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
        );
        receiversRegistered = true;
    }

    @Override
    protected void onStop() {
        if (receiversRegistered) {
            unregisterReceiver(liveReceiver);
            unregisterReceiver(microphoneStateReceiver);
            receiversRegistered = false;
        }
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        bottomNav.setSelectedItemId(R.id.nav_home);

        boolean monitoringEnabled = prefs.getBoolean("monitoring_enabled", false)
                && MonitoringService.running;
        microphoneActive = monitoringEnabled && MicrophoneService.recordingActive;

        // Monitoring that was started before this rule existed must not run without a profile
        if (monitoringEnabled && !ProfileGate.isComplete(this)) {
            setMonitoring(false);
            monitoringEnabled = false;
            microphoneActive = false;
            ProfileGate.showDialog(this, ProfileGate.missing(this));
        }

        setMonitoringSwitchChecked(monitoringEnabled);
        updateStatusUi(monitoringEnabled);
        updateMonitoringSubtitle();

        refreshQuickHelp();
        updateReadiness();
        warmUpNearbyCache();
    }

    @Override
    protected void onPause() {
        quickHandler.removeCallbacks(quickRefresh);
        super.onPause();
    }

    // ------------------------------------------------------------------
    // Quick help card: nearest hospital and police from the saved list
    // ------------------------------------------------------------------

    /** One line on Home: is this phone set up so the alert can really work? */
    private void updateReadiness() {
        List<ReadinessChecker.Check> checks = ReadinessChecker.run(this, -1);   // contacts are shown elsewhere
        int required = ReadinessChecker.problems(checks, ReadinessChecker.Level.REQUIRED);
        int recommended = ReadinessChecker.problems(checks, ReadinessChecker.Level.RECOMMENDED);

        if (required > 0) {
            tvReadiness.setText(required + (required == 1 ? " required setting needs" : " required settings need")
                    + " attention");
            tvReadiness.setTextColor(Color.parseColor("#D32F2F"));
        } else if (recommended > 0) {
            tvReadiness.setText("Ready. " + recommended + (recommended == 1 ? " tip" : " tips") + " to improve it");
            tvReadiness.setTextColor(Color.parseColor("#F57C00"));
        } else {
            tvReadiness.setText("This phone is ready");
            tvReadiness.setTextColor(Color.parseColor("#2E7D32"));
        }
    }

    private void refreshQuickHelp() {
        NearbyServicesCache.Snapshot snap = NearbyServicesCache.latest(this);
        bindQuick(btnQuickHospital, "HOSPITAL", snap == null ? null : snap.hospital, snap);
        bindQuick(btnQuickPolice, "POLICE", snap == null ? null : snap.police, snap);

        if (snap == null) {
            tvQuickHint.setText("The nearest hospital and police station appear here once your phone has "
                    + "found your location with internet. In an emergency, call 112.");
            tvQuickHint.setVisibility(View.VISIBLE);
        } else if (snap.hospital == null && snap.police == null) {
            tvQuickHint.setText("No hospital or police station found within 6 km on the map. Call 112.");
            tvQuickHint.setVisibility(View.VISIBLE);
        } else {
            tvQuickHint.setVisibility(View.GONE);
        }
    }

    private void bindQuick(MaterialButton button, String label,
                           NearbyServicesCache.Place place, NearbyServicesCache.Snapshot snap) {
        if (place == null) {
            button.setVisibility(View.GONE);
            return;
        }
        float meters = NearbyServicesCache.distanceFromFix(snap, place);
        String distance = meters < 1000
                ? String.format(Locale.US, "%d m", (int) meters)
                : String.format(Locale.US, "%.1f km", meters / 1000f);
        final boolean canCall = !place.phone.isEmpty();

        button.setText(label + ": " + place.name + "\n" + distance
                + (canCall ? " - tap to call" : " - tap for directions"));
        button.setVisibility(View.VISIBLE);
        button.setOnClickListener(v -> {
            try {
                if (canCall) {
                    startActivity(new Intent(Intent.ACTION_DIAL,
                            Uri.parse("tel:" + Uri.encode(place.phone))));
                } else {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(String.format(Locale.US,
                            "geo:%f,%f?q=%f,%f(%s)", place.lat, place.lon, place.lat, place.lon,
                            Uri.encode(place.name)))));
                }
            } catch (android.content.ActivityNotFoundException e) {
                Toast.makeText(this, "No app available for this", Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** Asks for the saved list to be refreshed, then redraws the card a few seconds later. */
    @SuppressLint("MissingPermission")
    private void warmUpNearbyCache() {
        if (!isLocationPermissionGranted()) return;
        try {
            LocationServices.getFusedLocationProviderClient(this).getLastLocation()
                    .addOnSuccessListener(loc -> {
                        if (loc == null) return;
                        NearbyServicesCache.refreshIfNeeded(getApplicationContext(), loc);
                        quickHandler.removeCallbacks(quickRefresh);
                        quickHandler.postDelayed(quickRefresh, 7000);
                    });
        } catch (SecurityException ignored) {
        }
    }

    private boolean isLocationPermissionGranted() {
        boolean fineLocation = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED;

        boolean coarseLocation = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED;

        return fineLocation || coarseLocation;
    }

    private void continueAfterLocationPermission() {
        if (isMicrophonePermissionGranted()) {
            enableMonitoring(true);
        } else {
            microphonePermissionLauncher.launch(
                    Manifest.permission.RECORD_AUDIO
            );
        }
    }


}
