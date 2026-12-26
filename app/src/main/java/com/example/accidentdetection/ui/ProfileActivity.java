package com.example.accidentdetection.ui;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.accidentdetection.R;
import com.example.accidentdetection.utils.BottomNavHelper;
import com.example.accidentdetection.utils.InputValidator;
import com.example.accidentdetection.utils.PhoneValidator;
import com.example.accidentdetection.utils.ProfileGate;
import com.example.accidentdetection.utils.ProfileRules;
import com.example.accidentdetection.utils.SessionManager;
import com.example.accidentdetection.utils.Watchers;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

/**
 * The medical profile. A real name and a blood group are REQUIRED: monitoring cannot be switched
 * on without them. Allergies, conditions and the doctor's number are optional.
 */
public class ProfileActivity extends AppCompatActivity {

    /** Set when the screen was opened because monitoring was blocked. */
    public static final String EXTRA_FROM_GATE = "from_gate";

    private static final String[] BLOOD_GROUPS = {
            ProfileRules.BLOOD_UNSELECTED, ProfileRules.BLOOD_UNKNOWN,
            "A+", "A-", "B+", "B-", "AB+", "AB-", "O+", "O-"};

    private TextInputEditText etName, etAllergies, etConditions, etDoctor;
    private TextInputLayout tilName, tilDoctor;
    private TextView tvBloodError;
    private Spinner spBlood;
    private SharedPreferences prefs;
    private boolean fromGate;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_profile);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets s = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(s.left, s.top, s.right, s.bottom);
            return insets;
        });

        prefs = getSharedPreferences("app_prefs", MODE_PRIVATE);
        fromGate = getIntent().getBooleanExtra(EXTRA_FROM_GATE, false);

        etName = findViewById(R.id.etName);
        etAllergies = findViewById(R.id.etAllergies);
        etConditions = findViewById(R.id.etConditions);
        etDoctor = findViewById(R.id.etDoctor);
        tilName = findViewById(R.id.tilName);
        tilDoctor = findViewById(R.id.tilDoctor);
        tvBloodError = findViewById(R.id.tvBloodError);
        spBlood = findViewById(R.id.spBlood);
        BottomNavigationView nav = findViewById(R.id.bottomNav);

        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, BLOOD_GROUPS);
        spBlood.setAdapter(adapter);

        loadProfile();

        // Banner: shown when monitoring was blocked by an incomplete profile
        TextView banner = findViewById(R.id.tvGateBanner);
        String missing = ProfileGate.missing(this);
        if (fromGate && !missing.isEmpty()) {
            banner.setText("To turn monitoring on, add " + missing + " and tap SAVE PROFILE.");
            banner.setVisibility(View.VISIBLE);
        }

        // An error goes away as soon as you start fixing it
        etName.addTextChangedListener(Watchers.after(() -> tilName.setError(null)));
        etDoctor.addTextChangedListener(Watchers.after(() -> tilDoctor.setError(null)));
        spBlood.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                tvBloodError.setVisibility(View.GONE);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) { }
        });

        findViewById(R.id.btnSave).setOnClickListener(v -> saveProfile());
        BottomNavHelper.setup(this, nav, R.id.nav_profile);
    }

    private void loadProfile() {
        // The login default "User" is a placeholder, not a name
        String sessionName = new SessionManager(this).getUserName();
        if ("User".equals(sessionName)) sessionName = "";

        etName.setText(prefs.getString("med_name", sessionName));
        etAllergies.setText(prefs.getString("med_allergies", ""));
        etConditions.setText(prefs.getString("med_conditions", ""));
        etDoctor.setText(prefs.getString("med_doctor", ""));

        String blood = prefs.getString("med_blood", ProfileRules.BLOOD_UNSELECTED);
        for (int i = 0; i < BLOOD_GROUPS.length; i++) {
            if (BLOOD_GROUPS[i].equals(blood)) spBlood.setSelection(i);
        }
    }

    private void saveProfile() {
        boolean ok = true;

        String name = InputValidator.cleanName(etName.getText().toString());
        String nameError = ProfileRules.nameProblem(name);
        tilName.setError(nameError);
        if (nameError != null) {
            ok = false;
            etName.requestFocus();
        }

        String blood = spBlood.getSelectedItem().toString();
        String bloodError = ProfileRules.bloodProblem(blood);
        if (bloodError != null) {
            tvBloodError.setText(bloodError);
            tvBloodError.setVisibility(View.VISIBLE);
            ok = false;
        }

        String doctor = etDoctor.getText().toString().trim();
        tilDoctor.setError(null);
        if (!doctor.isEmpty()) {
            String doctorError = PhoneValidator.validate(doctor);
            if (doctorError != null) {
                tilDoctor.setError(doctorError + " (or leave it empty)");
                ok = false;
            }
        }

        if (!ok) {
            Toast.makeText(this, "Please fix the highlighted fields", Toast.LENGTH_SHORT).show();
            return;
        }

        prefs.edit()
                .putString("med_name", name)
                .putString("med_blood", blood)
                .putString("med_allergies", etAllergies.getText().toString().trim())
                .putString("med_conditions", etConditions.getText().toString().trim())
                .putString("med_doctor", doctor)
                .apply();

        if (fromGate) {
            Toast.makeText(this, "Profile saved. You can turn monitoring on now.",
                    Toast.LENGTH_LONG).show();
            finish();                                   // back to Home
        } else {
            Toast.makeText(this, "Profile saved", Toast.LENGTH_SHORT).show();
        }
    }
}
