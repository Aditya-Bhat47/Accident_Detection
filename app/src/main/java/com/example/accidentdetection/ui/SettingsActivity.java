package com.example.accidentdetection.ui;

import android.content.Intent;
import android.content.SharedPreferences;
import android.Manifest;
import android.content.pm.ApplicationInfo;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.accidentdetection.R;
import com.example.accidentdetection.utils.BottomNavHelper;
import com.example.accidentdetection.utils.DrivingModeManager;
import com.example.accidentdetection.utils.PhoneValidator;
import com.example.accidentdetection.utils.ProfileGate;
import com.example.accidentdetection.utils.SosHelper;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.slider.Slider;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

public class SettingsActivity extends AppCompatActivity {

    // Keys shared with MonitoringService / AlertActivity
    public static final String KEY_SENSITIVITY = "sensitivity";       // 0 low, 1 medium, 2 high
    public static final String KEY_COUNTDOWN = "countdown_seconds";
    public static final String KEY_AUTO_CALL = "auto_call";
    public static final String KEY_SOS_MESSAGE = "sos_message";
    public static final String KEY_DEMO = "demo_mode";                // true = detections open a TEST alert
    public static final String KEY_SERVICES_ENABLED = "services_enabled";   // text police / hospital for severe accidents
    public static final String KEY_POLICE_PHONE = "police_phone";
    public static final String KEY_HOSPITAL_PHONE = "hospital_phone";
    public static final String DEFAULT_MESSAGE = "I may have been in an accident. Please help!";

    private SharedPreferences prefs;
    private TextView tvCountdown;
    private SwitchMaterial switchServices;
    private SwitchMaterial switchDriving;
    private TextInputLayout tilPolice, tilHospital;
    private TextInputEditText etPolice, etHospital;

    // "Physical activity" permission, needed to notice that you are in a vehicle
    private final ActivityResultLauncher<String> activityRecognitionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    turnDrivingModeOn();
                } else {
                    switchDriving.setChecked(false);
                    Toast.makeText(this, "Driving mode needs the Physical activity permission",
                            Toast.LENGTH_LONG).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_settings);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets s = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(s.left, s.top, s.right, s.bottom);
            return insets;
        });

        prefs = getSharedPreferences("app_prefs", MODE_PRIVATE);

        RadioGroup rg = findViewById(R.id.rgSensitivity);
        Slider slider = findViewById(R.id.sliderCountdown);
        tvCountdown = findViewById(R.id.tvCountdown);
        SwitchMaterial switchAutoCall = findViewById(R.id.switchAutoCall);
        SwitchMaterial switchDemo = findViewById(R.id.switchDemo);
        switchServices = findViewById(R.id.switchServices);
        tilPolice = findViewById(R.id.tilPolice);
        tilHospital = findViewById(R.id.tilHospital);
        etPolice = findViewById(R.id.etPolice);
        etHospital = findViewById(R.id.etHospital);
        TextInputEditText etMessage = findViewById(R.id.etSosMessage);
        BottomNavigationView nav = findViewById(R.id.bottomNav);

        // ----- load saved values -----
        int sens = prefs.getInt(KEY_SENSITIVITY, 1);
        rg.check(sens == 0 ? R.id.rbLow : sens == 2 ? R.id.rbHigh : R.id.rbMedium);

        int seconds = prefs.getInt(KEY_COUNTDOWN, 30);
        slider.setValue(seconds);
        updateCountdownLabel(seconds);

        switchAutoCall.setChecked(prefs.getBoolean(KEY_AUTO_CALL, false));
        switchDemo.setChecked(prefs.getBoolean(KEY_DEMO, false));
        switchServices.setChecked(prefs.getBoolean(KEY_SERVICES_ENABLED, false));
        etPolice.setText(prefs.getString(KEY_POLICE_PHONE, ""));
        etHospital.setText(prefs.getString(KEY_HOSPITAL_PHONE, ""));
        etMessage.setText(prefs.getString(KEY_SOS_MESSAGE, DEFAULT_MESSAGE));

        // ----- save on change -----
        rg.setOnCheckedChangeListener((group, checkedId) -> {
            int value = checkedId == R.id.rbLow ? 0 : checkedId == R.id.rbHigh ? 2 : 1;
            prefs.edit().putInt(KEY_SENSITIVITY, value).apply();
        });

        slider.addOnChangeListener((s, value, fromUser) -> {
            int v = (int) value;
            updateCountdownLabel(v);
            prefs.edit().putInt(KEY_COUNTDOWN, v).apply();
        });

        switchAutoCall.setOnCheckedChangeListener((b, checked) ->
                prefs.edit().putBoolean(KEY_AUTO_CALL, checked).apply());

        // ----- driving mode -----
        switchDriving = findViewById(R.id.switchDriving);
        switchDriving.setChecked(prefs.getBoolean(DrivingModeManager.KEY_DRIVING_MODE, false)
                && DrivingModeManager.hasPermission(this));
        switchDriving.setOnClickListener(v -> onDrivingSwitchClicked());
        setupDrivingTestButtons();

        // ----- police and hospital numbers (severe accidents only) -----
        switchServices.setOnClickListener(v -> onServicesSwitchClicked());
        findViewById(R.id.btnSaveServices).setOnClickListener(v -> {
            if (saveServiceNumbers()) {
                Toast.makeText(this, "Numbers saved", Toast.LENGTH_SHORT).show();
            }
        });

        switchDemo.setOnCheckedChangeListener((b, checked) -> {
            prefs.edit().putBoolean(KEY_DEMO, checked).apply();   // the running service picks this up at once
            Toast.makeText(this, checked
                            ? "Demo mode ON: a detection opens a TEST alert and sends nothing"
                            : "Demo mode OFF: real alerts will be sent",
                    Toast.LENGTH_LONG).show();
        });

        findViewById(R.id.btnSaveMessage).setOnClickListener(v -> {
            String msg = etMessage.getText().toString().trim();
            if (msg.isEmpty()) msg = DEFAULT_MESSAGE;
            prefs.edit().putString(KEY_SOS_MESSAGE, msg).apply();
            etMessage.setText(msg);
            Toast.makeText(this, "Message saved", Toast.LENGTH_SHORT).show();
        });

        // Opens the real alert screen in TEST mode: alarm, countdown, History entry, no SMS.
        findViewById(R.id.btnReadinessSettings).setOnClickListener(v ->
                startActivity(new Intent(this, ReadinessActivity.class)));
        findViewById(R.id.btnPrivacy).setOnClickListener(v -> {
            Intent privacy = new Intent(this, ConsentActivity.class);
            privacy.putExtra(ConsentActivity.EXTRA_VIEW_ONLY, true);
            startActivity(privacy);
        });

        findViewById(R.id.btnTest).setOnClickListener(v -> {
            Intent i = new Intent(this, AlertActivity.class);
            i.putExtra(AlertActivity.EXTRA_TYPE, SosHelper.TYPE_TEST);
            startActivity(i);
        });

        BottomNavHelper.setup(this, nav, R.id.nav_settings);
    }

    private void onDrivingSwitchClicked() {
        if (!switchDriving.isChecked()) {
            prefs.edit().putBoolean(DrivingModeManager.KEY_DRIVING_MODE, false).apply();
            DrivingModeManager.sync(this);
            Toast.makeText(this, "Driving mode off", Toast.LENGTH_SHORT).show();
            return;
        }
        String missing = ProfileGate.missing(this);
        if (!missing.isEmpty()) {                    // same rule as the Home switch
            switchDriving.setChecked(false);
            ProfileGate.showDialog(this, missing);
            return;
        }
        if (DrivingModeManager.hasPermission(this)) {
            turnDrivingModeOn();
        } else {
            activityRecognitionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION);
        }
    }

    private void turnDrivingModeOn() {
        prefs.edit().putBoolean(DrivingModeManager.KEY_DRIVING_MODE, true).apply();
        DrivingModeManager.sync(this);

        if (DrivingModeManager.hasBackgroundLocation(this)) {
            Toast.makeText(this, "Driving mode on: monitoring starts when you start driving",
                    Toast.LENGTH_LONG).show();
            return;
        }
        // Android only lets the app start monitoring in the background with this permission.
        new AlertDialog.Builder(this)
                .setTitle("One more setting")
                .setMessage("To start monitoring while the phone is in your pocket, open this app's "
                        + "Location permission and choose \"Allow all the time\".")
                .setPositiveButton("Open settings", (d, w) -> startActivity(
                        new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", getPackageName(), null))))
                .setNegativeButton("Later", null)
                .show();
    }

    /** Debug builds only: act out "started / stopped driving" without a car. */
    private void setupDrivingTestButtons() {
        boolean debug = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        findViewById(R.id.rowDrivingTest).setVisibility(debug ? View.VISIBLE : View.GONE);

        findViewById(R.id.btnSimDriveStart).setOnClickListener(v -> {
            if (!DrivingModeManager.isEnabled(this)) {
                Toast.makeText(this, "Turn driving mode on first", Toast.LENGTH_SHORT).show();
                return;
            }
            DrivingModeManager.simulate(this, true);
            Toast.makeText(this, "Simulated: you started driving", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.btnSimDriveEnd).setOnClickListener(v -> {
            DrivingModeManager.simulate(this, false);
            Toast.makeText(this, "Simulated: you left the vehicle (stops after 10 minutes)",
                    Toast.LENGTH_LONG).show();
        });
    }

    /** Turning the switch ON asks first: a false alarm to emergency services has real costs. */
    private void onServicesSwitchClicked() {
        if (!switchServices.isChecked()) {
            prefs.edit().putBoolean(KEY_SERVICES_ENABLED, false).apply();
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle("Text police and hospital?")
                .setMessage("For a SEVERE or CRITICAL accident the app will also text the numbers below.\n\n"
                        + "- Only automatic detections. Never a test, demo mode or manual SOS.\n"
                        + "- Use numbers that can receive SMS. Landlines cannot.\n"
                        + "- A false alarm sent to emergency services can cause real problems.\n\n"
                        + "Your emergency contacts are always texted.")
                .setPositiveButton("Enable", (d, w) -> {
                    if (!saveServiceNumbers()) {
                        switchServices.setChecked(false);
                        return;
                    }
                    boolean any = !prefs.getString(KEY_POLICE_PHONE, "").isEmpty()
                            || !prefs.getString(KEY_HOSPITAL_PHONE, "").isEmpty();
                    if (!any) {
                        Toast.makeText(this, "Enter at least one number first", Toast.LENGTH_LONG).show();
                        switchServices.setChecked(false);
                        return;
                    }
                    prefs.edit().putBoolean(KEY_SERVICES_ENABLED, true).apply();
                })
                .setNegativeButton("Cancel", (d, w) -> switchServices.setChecked(false))
                .setOnCancelListener(d -> switchServices.setChecked(false))
                .show();
    }

    /** Both numbers are optional, but a number that is entered must look real. */
    private boolean saveServiceNumbers() {
        tilPolice.setError(null);
        tilHospital.setError(null);

        String police = etPolice.getText().toString().trim();
        String hospital = etHospital.getText().toString().trim();

        if (!police.isEmpty()) {
            String error = PhoneValidator.validate(police);
            if (error != null) {
                tilPolice.setError(error);
                return false;
            }
        }
        if (!hospital.isEmpty()) {
            String error = PhoneValidator.validate(hospital);
            if (error != null) {
                tilHospital.setError(error);
                return false;
            }
        }

        prefs.edit()
                .putString(KEY_POLICE_PHONE, police)
                .putString(KEY_HOSPITAL_PHONE, hospital)
                .apply();
        return true;
    }

    private void updateCountdownLabel(int seconds) {
        tvCountdown.setText("Alert countdown: " + seconds + " seconds");
    }
}
