package com.example.accidentdetection.utils;

import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.core.content.FileProvider;

import com.example.accidentdetection.database.AppDatabase;
import com.example.accidentdetection.database.HistoryEntry;
import com.example.accidentdetection.detection.EventDetails;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Creates PDF reports with Android's built-in PdfDocument (no library needed) and shares them.
 * Reports are written to the cache folder and handed to the share sheet through FileProvider.
 */
public final class PdfExporter {

    private PdfExporter() { }

    public interface Callback {
        /** Main thread. file == null means it failed and error says why. */
        void onResult(File file, String error);
    }

    private interface Writer {
        void write(Doc doc) throws IOException;
    }

    private static final int PAGE_W = 595;      // A4 in points
    private static final int PAGE_H = 842;
    private static final int MARGIN = 42;

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    public static void exportEvent(Context context, HistoryEntry entry, Callback callback) {
        final Context app = context.getApplicationContext();
        run(app, callback, "AccidentAlert_event_" + stamp(), doc -> writeEvent(app, doc, entry));
    }

    public static void exportAll(Context context, List<HistoryEntry> entries, Callback callback) {
        final Context app = context.getApplicationContext();
        run(app, callback, "AccidentAlert_history_" + stamp(), doc -> writeAll(app, doc, entries));
    }

    /** Opens the share sheet (Drive, WhatsApp, e-mail, "save to files"...). Call with an Activity. */
    public static void share(Context context, File file) {
        Uri uri = FileProvider.getUriForFile(context,
                context.getPackageName() + ".fileprovider", file);
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("application/pdf");
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.putExtra(Intent.EXTRA_SUBJECT, "Accident Alert report");
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        context.startActivity(Intent.createChooser(send, "Share report"));
    }

    // ------------------------------------------------------------------
    // Plumbing
    // ------------------------------------------------------------------

    private static void run(Context app, Callback callback, String name, Writer writer) {
        final Handler main = new Handler(Looper.getMainLooper());
        AppDatabase.executor.execute(() -> {
            File result = null;
            String error = null;
            Doc doc = null;
            try {
                File dir = new File(app.getCacheDir(), "reports");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                deleteOld(dir);

                doc = new Doc();
                writer.write(doc);
                result = doc.save(new File(dir, name + ".pdf"));
            } catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            } finally {
                if (doc != null) {
                    try {
                        doc.close();
                    } catch (Exception ignored) {
                    }
                }
            }
            final File f = result;
            final String err = error;
            main.post(() -> callback.onResult(f, err));
        });
    }

    /** Old reports are only needed for the moment they are shared. */
    private static void deleteOld(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return;
        long limit = System.currentTimeMillis() - 24L * 60 * 60 * 1000;
        for (File f : files) {
            //noinspection ResultOfMethodCallIgnored
            if (f.lastModified() < limit) f.delete();
        }
    }

    private static String stamp() {
        return new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
    }

    private static String when(long millis) {
        return new SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(new Date(millis));
    }

    private static String person(Context app) {
        return app.getSharedPreferences("app_prefs", Context.MODE_PRIVATE).getString("med_name", "");
    }

    // ------------------------------------------------------------------
    // Report contents
    // ------------------------------------------------------------------

    private static void writeEvent(Context app, Doc d, HistoryEntry e) {
        EventDetails ed = EventDetails.decode(e.details);
        String name = person(app);

        d.title("Accident Alert - event report");
        d.muted("Generated " + when(System.currentTimeMillis())
                + (name.isEmpty() ? "" : "   |   Person: " + name));
        d.rule();

        d.heading("Event");
        d.kv("Type", e.type);
        d.kv("Time", when(e.timestamp));
        d.kv("Status", e.status);
        d.kv("Location", e.mapLink == null || e.mapLink.isEmpty() ? "not available" : e.mapLink);

        if (ed != null && ed.hasSensors) {
            d.gap(8);
            d.heading("Severity (estimated)");
            d.kv("Level", ed.severityLabel + " (" + ed.severityIndex + "/100)");
            d.kv("Because", ed.factors.isEmpty() ? "-" : ed.factors);
            d.kv("Detection confidence", ed.confidence + "/100");

            d.gap(8);
            d.heading("Sensor readings");
            d.kv("Impact", String.format(Locale.US, "%.1f g", ed.peakG));
            d.kv("Speed before", String.format(Locale.US, "%.0f km/h", ed.speedBeforeKmh));
            d.kv("Rotation", String.format(Locale.US, "%.1f rad/s", ed.spinRadPerSec));
            d.kv("Orientation change", String.format(Locale.US, "%.0f degrees", ed.tiltDeg));
            d.kv("Sound", ed.soundDbAbove >= 12f
                    ? String.format(Locale.US, "+%.0f dB above the background", ed.soundDbAbove)
                    : "no loud sound");
            d.kv("Response", ed.noResponse ? "No response to the alert" : "The person answered the alert");
        } else if (ed != null) {
            d.gap(8);
            d.heading("Details");
            d.body("Manual alert: no sensor readings were recorded.");
        }

        if (ed != null && (ed.contactsReached > 0 || ed.servicesTexted)) {
            d.gap(8);
            d.heading("Who was alerted");
            d.kv("Emergency contacts", String.valueOf(ed.contactsReached));
            d.kv("Police / hospital", ed.servicesTexted ? "Texted" : "Not texted");
            String sms = SosHelper.smsSummary(app, e.id);
            if (!sms.isEmpty()) d.kv("Delivery", sms);
        }

        d.gap(14);
        d.muted("Severity is an estimate made from phone sensors. It is not a medical assessment.");
    }

    private static void writeAll(Context app, Doc d, List<HistoryEntry> list) {
        String name = person(app);
        int sent = 0, cancelled = 0, tests = 0;
        for (HistoryEntry e : list) {
            String s = (e.status == null ? "" : e.status).toLowerCase(Locale.ROOT);
            String t = (e.type == null ? "" : e.type).toLowerCase(Locale.ROOT);
            if (t.contains("test")) tests++;
            else if (s.contains("cancel")) cancelled++;
            else sent++;
        }

        d.title("Accident Alert - history");
        d.muted("Generated " + when(System.currentTimeMillis())
                + (name.isEmpty() ? "" : "   |   Person: " + name));
        d.rule();
        d.body(list.size() + " events: " + sent + " alerts sent, " + cancelled + " cancelled, "
                + tests + " tests.");
        d.gap(8);

        d.tableHeader();
        for (HistoryEntry e : list) {
            EventDetails ed = EventDetails.decode(e.details);
            String severity = ed != null && ed.hasSensors
                    ? ed.severityLabel + " " + ed.severityIndex : "-";
            d.tableRow(when(e.timestamp), e.type, severity, e.status);
        }

        d.gap(14);
        d.muted("Severity is an estimate made from phone sensors, not a medical assessment.");
    }

    // ------------------------------------------------------------------
    // A tiny page writer: wrapping, page breaks and a footer
    // ------------------------------------------------------------------

    private static final class Doc {
        private static final float LABEL_W = 128f;

        private final PdfDocument pdf = new PdfDocument();
        private PdfDocument.Page page;
        private Canvas canvas;
        private int pageNo = 0;
        private float y;

        private final Paint titlePaint = paint(20, true, "#B71C1C");
        private final Paint headingPaint = paint(13, true, "#212121");
        private final Paint bodyPaint = paint(11, false, "#212121");
        private final Paint boldPaint = paint(11, true, "#212121");
        private final Paint mutedPaint = paint(9.5f, false, "#757575");
        private final Paint rulePaint = new Paint();

        // table columns (x offsets from the left margin, and widths)
        private final float[] colX = {0, 122, 250, 330};
        private final float[] colW = {116, 122, 74, PAGE_W - 2 * MARGIN - 330};

        Doc() {
            rulePaint.setColor(Color.parseColor("#BDBDBD"));
            rulePaint.setStrokeWidth(0.8f);
            newPage();
        }

        private static Paint paint(float size, boolean bold, String color) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setTextSize(size);
            p.setColor(Color.parseColor(color));
            p.setTypeface(bold ? Typeface.create(Typeface.DEFAULT, Typeface.BOLD) : Typeface.DEFAULT);
            return p;
        }

        private void newPage() {
            closePage();
            pageNo++;
            page = pdf.startPage(new PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create());
            canvas = page.getCanvas();
            y = MARGIN;
        }

        private void closePage() {
            if (page == null) return;
            canvas.drawText("Accident Alert report  -  page " + pageNo, MARGIN, PAGE_H - 22, mutedPaint);
            pdf.finishPage(page);
            page = null;
        }

        private void ensure(float needed) {
            if (y + needed > PAGE_H - MARGIN - 14) newPage();
        }

        void title(String text) {
            ensure(30);
            canvas.drawText(text, MARGIN, y + titlePaint.getTextSize(), titlePaint);
            y += titlePaint.getTextSize() * 1.5f;
        }

        void heading(String text) {
            ensure(26);
            y += 4;
            canvas.drawText(text, MARGIN, y + headingPaint.getTextSize(), headingPaint);
            y += headingPaint.getTextSize() * 1.5f;
        }

        void body(String text) { wrapped(text, bodyPaint, MARGIN, PAGE_W - 2 * MARGIN); }

        void muted(String text) { wrapped(text, mutedPaint, MARGIN, PAGE_W - 2 * MARGIN); }

        void gap(float h) { y += h; }

        void rule() {
            ensure(10);
            y += 4;
            canvas.drawLine(MARGIN, y, PAGE_W - MARGIN, y, rulePaint);
            y += 8;
        }

        /** A label on the left and a value that may wrap on the right. */
        void kv(String label, String value) {
            ensure(bodyPaint.getTextSize() * 2.7f);
            canvas.drawText(label, MARGIN, y + boldPaint.getTextSize(), boldPaint);
            wrapped(value == null || value.isEmpty() ? "-" : value, bodyPaint,
                    MARGIN + LABEL_W, PAGE_W - 2 * MARGIN - LABEL_W);
        }

        void tableHeader() {
            ensure(24);
            String[] heads = {"Date and time", "Type", "Severity", "Status"};
            for (int i = 0; i < heads.length; i++) {
                canvas.drawText(heads[i], MARGIN + colX[i], y + boldPaint.getTextSize(), boldPaint);
            }
            y += boldPaint.getTextSize() + 5;
            canvas.drawLine(MARGIN, y, PAGE_W - MARGIN, y, rulePaint);
            y += 5;
        }

        void tableRow(String... cells) {
            float rowH = bodyPaint.getTextSize() + 7;
            if (y + rowH > PAGE_H - MARGIN - 14) {
                newPage();
                tableHeader();
            }
            for (int i = 0; i < cells.length && i < colX.length; i++) {
                canvas.drawText(fit(cells[i], bodyPaint, colW[i]), MARGIN + colX[i],
                        y + bodyPaint.getTextSize(), bodyPaint);
            }
            y += rowH;
        }

        private String fit(String text, Paint p, float width) {
            if (text == null) return "";
            if (p.measureText(text) <= width) return text;
            int n = p.breakText(text, true, width - p.measureText("..."), null);
            return text.substring(0, Math.max(0, n)) + "...";
        }

        private void wrapped(String text, Paint p, float x, float maxWidth) {
            float lineH = p.getTextSize() * 1.35f;
            for (String paragraph : text.split("\n", -1)) {
                String rest = paragraph.trim();
                if (rest.isEmpty()) {
                    y += lineH * 0.6f;
                    continue;
                }
                while (!rest.isEmpty()) {
                    int fit = p.breakText(rest, true, maxWidth, null);
                    if (fit <= 0) fit = 1;
                    if (fit < rest.length()) {
                        int space = rest.lastIndexOf(' ', fit);
                        if (space > 0) fit = space;
                    }
                    String line = rest.substring(0, fit).trim();
                    rest = rest.substring(fit).trim();
                    ensure(lineH);
                    canvas.drawText(line, x, y + p.getTextSize(), p);
                    y += lineH;
                }
            }
        }

        File save(File out) throws IOException {
            closePage();
            try (FileOutputStream stream = new FileOutputStream(out)) {
                pdf.writeTo(stream);
            }
            return out;
        }

        void close() {
            pdf.close();
        }
    }
}
