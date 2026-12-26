package com.example.accidentdetection.adapters;

import android.content.Intent;
import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.accidentdetection.R;
import com.example.accidentdetection.database.HistoryEntry;
import com.example.accidentdetection.detection.EventDetails;
import com.example.accidentdetection.ui.HistoryDetailActivity;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class HistoryAdapter extends RecyclerView.Adapter<HistoryAdapter.VH> {

    /** Red for the serious levels, green for a minor one. Shared with the details screen. */
    public static int severityColor(String label) {
        if ("CRITICAL".equals(label)) return Color.parseColor("#B71C1C");
        if ("SEVERE".equals(label)) return Color.parseColor("#D32F2F");
        if ("MODERATE".equals(label)) return Color.parseColor("#F57C00");
        if ("MINOR".equals(label)) return Color.parseColor("#2E7D32");
        return Color.parseColor("#757575");
    }

    private List<HistoryEntry> items = new ArrayList<>();
    private final SimpleDateFormat format =
            new SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault());

    public void setItems(List<HistoryEntry> list) {
        items = list;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new VH(LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_history, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        HistoryEntry e = items.get(position);
        h.tvType.setText(e.type);
        h.tvStatus.setText(e.status);
        h.tvDate.setText(format.format(new Date(e.timestamp)));

        String s = e.status == null ? "" : e.status.toLowerCase(Locale.ROOT);
        int color;
        if (s.contains("fail")) color = Color.parseColor("#E65100");         // nothing reached anyone
        else if (s.contains("partial")) color = Color.parseColor("#F57C00"); // only some parts arrived
        else if (s.contains("sent") || s.contains("requested"))
            color = Color.parseColor("#D32F2F");                            // alert went out
        else if (s.contains("cancel") || s.contains("safe"))
            color = Color.parseColor("#2E7D32");                            // user was fine
        else color = Color.parseColor("#1976D2");                           // test
        h.tvStatus.setTextColor(color);

        EventDetails details = EventDetails.decode(e.details);
        if (details != null && details.hasSensors) {
            h.tvSeverity.setText("Severity: " + details.severityLabel + " (" + details.severityIndex + "/100)");
            h.tvSeverity.setTextColor(severityColor(details.severityLabel));
            h.tvSeverity.setVisibility(View.VISIBLE);
        } else {
            h.tvSeverity.setVisibility(View.GONE);
        }

        h.itemView.setOnClickListener(v -> {
            Intent open = new Intent(v.getContext(), HistoryDetailActivity.class);
            open.putExtra(HistoryDetailActivity.EXTRA_ID, e.id);
            v.getContext().startActivity(open);
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        TextView tvType, tvStatus, tvDate, tvMap, tvSeverity;

        VH(View v) {
            super(v);
            tvType = v.findViewById(R.id.tvType);
            tvStatus = v.findViewById(R.id.tvStatus);
            tvDate = v.findViewById(R.id.tvDate);
            tvMap = v.findViewById(R.id.tvMap);
            tvSeverity = v.findViewById(R.id.tvSeverity);
        }
    }
}
