package com.example.accidentdetection.ui;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.accidentdetection.R;
import com.example.accidentdetection.adapters.HistoryAdapter;
import com.example.accidentdetection.database.AppDatabase;
import com.example.accidentdetection.database.HistoryEntry;
import com.example.accidentdetection.detection.EventDetails;
import com.example.accidentdetection.utils.PdfExporter;
import com.example.accidentdetection.utils.SosHelper;
import com.google.android.material.button.MaterialButton;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Everything the app recorded about one alert, with a PDF export. */
public class HistoryDetailActivity extends AppCompatActivity {

    public static final String EXTRA_ID = "history_id";

    private HistoryEntry entry;
    private MaterialButton btnPdf;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_history_detail);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets s = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(s.left, s.top, s.right, s.bottom);
            return insets;
        });

        btnPdf = findViewById(R.id.btnPdf);
        findViewById(R.id.tvBack).setOnClickListener(v -> finish());

        int id = getIntent().getIntExtra(EXTRA_ID, -1);
        if (id < 0) {
            finish();
            return;
        }

        AppDatabase.executor.execute(() -> {
            HistoryEntry loaded = AppDatabase.get(this).historyDao().getById(id);
            String sms = loaded == null ? "" : SosHelper.smsSummary(this, loaded.id);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (loaded == null) {
                    Toast.makeText(this, "This event no longer exists", Toast.LENGTH_SHORT).show();
                    finish();
                    return;
                }
                entry = loaded;
                show(loaded, sms);
            });
        });
    }

    private void show(HistoryEntry e, String smsSummary) {
        EventDetails d = EventDetails.decode(e.details);

        ((TextView) findViewById(R.id.tvTitle)).setText(e.type);
        ((TextView) findViewById(R.id.tvWhen)).setText(
                new SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())
                        .format(new Date(e.timestamp)));

        TextView tvStatus = findViewById(R.id.tvStatus);
        tvStatus.setText(e.status);
        tvStatus.setTextColor(statusColor(e.status));

        // ----- severity -----
        View cardSeverity = findViewById(R.id.cardSeverity);
        if (d != null && d.hasSensors) {
            cardSeverity.setVisibility(View.VISIBLE);
            TextView label = findViewById(R.id.tvSevLabel);
            label.setText(d.severityLabel + "  " + d.severityIndex + "/100");
            label.setTextColor(HistoryAdapter.severityColor(d.severityLabel));
            ((TextView) findViewById(R.id.tvSevFactors)).setText(
                    d.factors.isEmpty() ? "No further detail" : capitalize(d.factors));
            ((TextView) findViewById(R.id.tvConfidence)).setText(
                    "Detection confidence: " + d.confidence + "/100");
        }

        // ----- sensor readings -----
        TextView sensors = findViewById(R.id.tvSensors);
        if (d == null) {
            sensors.setText("No detailed readings were saved for this older event.");
        } else if (!d.hasSensors) {
            sensors.setText("Manual alert: there are no sensor readings.");
        } else {
            sensors.setText(String.format(Locale.US,
                    "Impact: %.1f g\nSpeed before: %.0f km/h\nRotation: %.1f rad/s\n"
                            + "Orientation change: %.0f degrees\nSound: %s\nResponse: %s",
                    d.peakG, d.speedBeforeKmh, d.spinRadPerSec, d.tiltDeg,
                    d.soundDbAbove >= 12f
                            ? String.format(Locale.US, "+%.0f dB above the background", d.soundDbAbove)
                            : "no loud sound",
                    d.noResponse ? "no response to the alert" : "the person answered"));
        }

        // ----- who was alerted -----
        TextView delivery = findViewById(R.id.tvDelivery);
        String status = e.status == null ? "" : e.status.toLowerCase(Locale.ROOT);
        if (status.contains("cancel") || (e.type != null && e.type.toLowerCase(Locale.ROOT).contains("test"))) {
            delivery.setText("No message was sent.");
        } else if (d == null) {
            delivery.setText(smsSummary.isEmpty() ? "No delivery details were saved." : smsSummary);
        } else {
            StringBuilder sb = new StringBuilder();
            sb.append("Emergency contacts reached: ").append(d.contactsReached);
            sb.append("\nPolice / hospital texted: ").append(d.servicesTexted ? "yes" : "no");
            if (!smsSummary.isEmpty()) sb.append("\n").append(smsSummary);
            delivery.setText(sb.toString());
        }

        // ----- location -----
        MaterialButton btnMap = findViewById(R.id.btnMap);
        if (e.mapLink != null && !e.mapLink.isEmpty()) {
            btnMap.setVisibility(View.VISIBLE);
            btnMap.setOnClickListener(v -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(e.mapLink)));
                } catch (ActivityNotFoundException ex) {
                    Toast.makeText(this, "No app available to open the map", Toast.LENGTH_SHORT).show();
                }
            });
        }

        btnPdf.setOnClickListener(v -> exportPdf());
        findViewById(R.id.btnDelete).setOnClickListener(v -> confirmDelete());
    }

    private void exportPdf() {
        if (entry == null) return;
        btnPdf.setEnabled(false);
        btnPdf.setText("CREATING PDF...");
        PdfExporter.exportEvent(this, entry, (file, error) -> {
            btnPdf.setEnabled(true);
            btnPdf.setText("EXPORT THIS EVENT AS PDF");
            if (isFinishing() || isDestroyed()) return;
            if (file != null) {
                PdfExporter.share(this, file);
            } else {
                Toast.makeText(this, "Could not create the PDF: " + error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void confirmDelete() {
        if (entry == null) return;
        final int id = entry.id;
        new AlertDialog.Builder(this)
                .setTitle("Delete this event?")
                .setMessage("It will be removed from your history.")
                .setPositiveButton("Delete", (d, w) -> {
                    AppDatabase.executor.execute(() ->
                            AppDatabase.get(this).historyDao().deleteById(id));
                    finish();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static int statusColor(String status) {
        String s = status == null ? "" : status.toLowerCase(Locale.ROOT);
        if (s.contains("fail")) return Color.parseColor("#E65100");
        if (s.contains("partial")) return Color.parseColor("#F57C00");
        if (s.contains("sent") || s.contains("requested")) return Color.parseColor("#D32F2F");
        if (s.contains("cancel") || s.contains("safe")) return Color.parseColor("#2E7D32");
        return Color.parseColor("#1976D2");
    }
}
