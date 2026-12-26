package com.example.accidentdetection.ui;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.CheckBox;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.accidentdetection.R;
import com.example.accidentdetection.utils.StartRouter;
import com.google.android.material.button.MaterialButton;

/**
 * Shown once before anything else: what the app does, what it shares and where it falls short.
 * Opened again from Settings (view-only) as "Privacy and terms".
 */
public class ConsentActivity extends AppCompatActivity {

    public static final String EXTRA_VIEW_ONLY = "view_only";

    private static final String TEXT =
            "WHAT THIS APP DOES\n"
                    + "It watches your phone's motion sensors and GPS. If it thinks you may have had an "
                    + "accident, it counts down 30 seconds. If you do not answer, it sends an SMS to the "
                    + "emergency contacts you chose.\n\n"
                    + "WHAT IT SENDS\n"
                    + "- Your name, blood group, allergies and medical notes from your Profile\n"
                    + "- A map link with your location\n"
                    + "- An estimate of how serious the accident may be\n"
                    + "- If you turn it on in Settings: the same to a police station and hospital number "
                    + "you enter\n"
                    + "Your phone company may charge for these SMS.\n\n"
                    + "THE MICROPHONE\n"
                    + "If you allow it, the microphone only measures how loud a sound is, to help tell a "
                    + "crash from a dropped phone. Sound is never recorded, saved or sent.\n\n"
                    + "WHERE YOUR DATA IS\n"
                    + "Your profile, contacts and history stay on this phone. Nothing is uploaded to a "
                    + "server in this version. The map and the nearest hospital and police list ask "
                    + "OpenStreetMap services, which means your approximate location is sent to them.\n\n"
                    + "IMPORTANT LIMITS\n"
                    + "- This is not a certified safety device. It can miss an accident and it can raise "
                    + "a false alarm.\n"
                    + "- It needs a working SIM, mobile signal, GPS, battery and the right settings. "
                    + "Use the Phone readiness check.\n"
                    + "- Never rely on it alone. In an emergency, call 112.\n\n"
                    + "YOUR CONTACTS\n"
                    + "Tell the people you add that they may receive an emergency message. Test the app "
                    + "with your own number first.";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_consent);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets s = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(s.left, s.top, s.right, s.bottom);
            return insets;
        });

        boolean viewOnly = getIntent().getBooleanExtra(EXTRA_VIEW_ONLY, false);

        ((TextView) findViewById(R.id.tvConsentBody)).setText(TEXT);
        CheckBox agree = findViewById(R.id.cbAgree);
        MaterialButton btnAgree = findViewById(R.id.btnAgree);
        MaterialButton btnExit = findViewById(R.id.btnExit);

        if (viewOnly) {
            ((TextView) findViewById(R.id.tvConsentTitle)).setText("Privacy and terms");
            agree.setVisibility(View.GONE);
            btnExit.setVisibility(View.GONE);
            btnAgree.setText("CLOSE");
            btnAgree.setOnClickListener(v -> finish());
            return;
        }

        btnAgree.setEnabled(false);
        agree.setOnCheckedChangeListener((b, checked) -> btnAgree.setEnabled(checked));
        btnAgree.setOnClickListener(v -> {
            SharedPreferences prefs = getSharedPreferences("app_prefs", MODE_PRIVATE);
            prefs.edit().putBoolean(StartRouter.KEY_CONSENT, true).apply();

            Intent next = new Intent(this, StartRouter.next(this));
            next.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(next);
            finish();
        });
        btnExit.setOnClickListener(v -> finishAffinity());
    }
}
