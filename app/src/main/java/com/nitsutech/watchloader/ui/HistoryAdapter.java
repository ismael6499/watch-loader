package com.nitsutech.watchloader.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.nitsutech.watchloader.R;
import com.nitsutech.watchloader.common.InstallResult;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Displays recent APK installation attempts and results from the watch.
 */
public final class HistoryAdapter extends RecyclerView.Adapter<HistoryAdapter.ViewHolder> {

    public interface OnItemClickListener {
        void onHistoryItemClicked(InstallResult item);
    }

    private final List<InstallResult> items = new ArrayList<>();
    private final OnItemClickListener listener;

    public HistoryAdapter(OnItemClickListener listener) {
        this.listener = listener;
    }

    public void submitList(List<InstallResult> newItems) {
        items.clear();
        if (newItems != null) {
            items.addAll(newItems);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_history, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        InstallResult item = items.get(position);
        Context ctx = holder.itemView.getContext();

        String title = item.appLabel.isEmpty() ? item.packageName : item.appLabel;
        if (title.isEmpty()) {
            title = ctx.getString(R.string.app_name);
        }
        holder.title.setText(title);

        String formattedTime = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(new Date(item.timestampMs));
        String version = item.versionName.isEmpty() ? "?" : item.versionName;
        holder.subtitle.setText(ctx.getString(R.string.history_item_subtitle, version, formattedTime));

        if (item.success) {
            holder.statusIcon.setImageResource(R.drawable.ic_check_circle);
            int color = ContextCompat.getColor(ctx, R.color.status_success);
            holder.statusIcon.setColorFilter(color);
            holder.statusLabel.setText(R.string.status_short_success);
            holder.statusLabel.setTextColor(color);
        } else {
            holder.statusIcon.setImageResource(R.drawable.ic_error);
            int color = ContextCompat.getColor(ctx, R.color.status_error);
            holder.statusIcon.setColorFilter(color);
            holder.statusLabel.setText(R.string.status_short_failed);
            holder.statusLabel.setTextColor(color);
        }

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onHistoryItemClicked(item);
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class ViewHolder extends RecyclerView.ViewHolder {
        final ImageView statusIcon;
        final TextView title;
        final TextView subtitle;
        final TextView statusLabel;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            statusIcon = itemView.findViewById(R.id.itemStatusIcon);
            title = itemView.findViewById(R.id.itemTitle);
            subtitle = itemView.findViewById(R.id.itemSubtitle);
            statusLabel = itemView.findViewById(R.id.itemStatusLabel);
        }
    }
}
