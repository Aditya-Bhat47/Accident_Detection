package com.example.accidentdetection.ui;

import android.content.ActivityNotFoundException;
import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.accidentdetection.R;
import com.example.accidentdetection.database.AppDatabase;
import com.example.accidentdetection.utils.ReadinessChecker;
import com.example.accidentdetection.utils.ReadinessChecker.Check;
import com.example.accidentdetection.utils.ReadinessChecker.Level;
import com.google.android.material.button.MaterialButton;

import java.util.List;

/** A checklist of everything the phone needs before the app can really protect you. */
public class ReadinessActivity extends AppCompatActivity {

    private static final int GREEN = Color.parseColor("#2E7D32");
    private static final int RED = Color.parseColor("#D32F2F");
    private static final int AMBER = Color.parseColor("#F57C00");
    private static final int GREY = Color.parseColor("#9E9E9E");

    private LinearLayout llChecks;
    private TextView tvSummary;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_readiness);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets s = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(s.left, s.top, s.right, s.bottom);
            return insets;
        });

        llChecks = findViewById(R.id.llChecks);
        tvSummary = findViewById(R.id.tvSummary);
        findViewById(R.id.tvBack).setOnClickListener(v -> finish());
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The contact count comes from the database, so ask it off the main thread
        AppDatabase.executor.execute(() -> {
            int contacts = AppDatabase.get(this).contactDao().getAllNow().size();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                render(ReadinessChecker.run(this, contacts));
            });
        });
    }

    private void render(List<Check> checks) {
        llChecks.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);

        for (Check c : checks) {
            View row = inflater.inflate(R.layout.item_readiness, llChecks, false);
            TextView dot = row.findViewById(R.id.tvDot);
            ((TextView) row.findViewById(R.id.tvCheckTitle)).setText(c.title);
            ((TextView) row.findViewById(R.id.tvCheckDetail)).setText(c.detail);
            MaterialButton fix = row.findViewById(R.id.btnFix);

            if (c.ok) {
                dot.setText("\u2714");
                dot.setTextColor(GREEN);
            } else if (c.level == Level.REQUIRED) {
                dot.setText("\u2718");
                dot.setTextColor(RED);
            } else if (c.level == Level.RECOMMENDED) {
                dot.setText("!");
                dot.setTextColor(AMBER);
            } else {
                dot.setText("-");
                dot.setTextColor(GREY);
            }

            if (!c.ok && c.fix != null) {
                fix.setText(c.fixLabel);
                fix.setVisibility(View.VISIBLE);
                fix.setOnClickListener(v -> {
                    try {
                        startActivity(c.fix);
                    } catch (ActivityNotFoundException | SecurityException e) {
                        Toast.makeText(this, "Open this in your phone's Settings app",
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
            llChecks.addView(row);
        }

        int required = ReadinessChecker.problems(checks, Level.REQUIRED);
        int recommended = ReadinessChecker.problems(checks, Level.RECOMMENDED);
        if (required > 0) {
            tvSummary.setText(required + (required == 1 ? " required item needs" : " required items need")
                    + " attention. The alert may not work.");
            tvSummary.setTextColor(RED);
        } else if (recommended > 0) {
            tvSummary.setText("Ready, but " + recommended
                    + (recommended == 1 ? " setting would make" : " settings would make")
                    + " it more reliable.");
            tvSummary.setTextColor(AMBER);
        } else {
            tvSummary.setText("This phone is ready.");
            tvSummary.setTextColor(GREEN);
        }
    }
}
