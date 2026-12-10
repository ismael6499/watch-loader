package com.nitsutech.watchloader.ui;

import android.annotation.SuppressLint;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.nitsutech.watchloader.R;
import com.nitsutech.watchloader.data.DashboardCardOrderRepository;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Adapter for the card-reordering dialog supporting drag handles and one-tap up/down buttons.
 */
public final class ReorderCardsAdapter extends RecyclerView.Adapter<ReorderCardsAdapter.ViewHolder> {

    public interface DragStartListener {
        void onStartDrag(RecyclerView.ViewHolder viewHolder);
    }

    private static final String PAYLOAD_ARROWS = "arrows";

    private final List<String> cardIds = new ArrayList<>();
    private final DragStartListener dragStartListener;

    public ReorderCardsAdapter(List<String> initialOrder, DragStartListener dragStartListener) {
        if (initialOrder != null) {
            this.cardIds.addAll(initialOrder);
        }
        this.dragStartListener = dragStartListener;
    }

    public List<String> getOrderedIds() {
        return new ArrayList<>(cardIds);
    }

    public void setOrder(List<String> newOrder) {
        cardIds.clear();
        if (newOrder != null) {
            cardIds.addAll(newOrder);
        }
        notifyDataSetChanged();
    }

    public boolean moveItem(int fromPosition, int toPosition, boolean refreshArrowsNow) {
        if (fromPosition < 0 || toPosition < 0
                || fromPosition >= cardIds.size() || toPosition >= cardIds.size()
                || fromPosition == toPosition) {
            return false;
        }
        Collections.swap(cardIds, fromPosition, toPosition);
        notifyItemMoved(fromPosition, toPosition);
        if (refreshArrowsNow) {
            notifyArrowStatesChanged();
        }
        return true;
    }

    public void notifyArrowStatesChanged() {
        notifyItemRangeChanged(0, cardIds.size(), PAYLOAD_ARROWS);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_reorder_card, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        onBindViewHolder(holder, position, Collections.emptyList());
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position, @NonNull List<Object> payloads) {
        String cardId = cardIds.get(position);
        boolean arrowsOnly = !payloads.isEmpty() && PAYLOAD_ARROWS.equals(payloads.get(0));

        if (!arrowsOnly) {
            holder.iconCard.setImageResource(resolveIconRes(cardId));
            holder.textTitle.setText(resolveTitleRes(cardId));

            holder.dragHandle.setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN && dragStartListener != null) {
                    dragStartListener.onStartDrag(holder);
                }
                return false;
            });

            holder.btnMoveUp.setOnClickListener(v -> {
                int pos = holder.getBindingAdapterPosition();
                if (pos > 0) {
                    moveItem(pos, pos - 1, true);
                }
            });

            holder.btnMoveDown.setOnClickListener(v -> {
                int pos = holder.getBindingAdapterPosition();
                if (pos >= 0 && pos < cardIds.size() - 1) {
                    moveItem(pos, pos + 1, true);
                }
            });
        }

        boolean canMoveUp = position > 0;
        boolean canMoveDown = position < cardIds.size() - 1;
        holder.btnMoveUp.setEnabled(canMoveUp);
        holder.btnMoveUp.setAlpha(canMoveUp ? 1.0f : 0.3f);
        holder.btnMoveDown.setEnabled(canMoveDown);
        holder.btnMoveDown.setAlpha(canMoveDown ? 1.0f : 0.3f);
    }

    @Override
    public int getItemCount() {
        return cardIds.size();
    }

    private int resolveIconRes(String cardId) {
        switch (cardId) {
            case DashboardCardOrderRepository.CARD_PHONE_ADB:
                return R.drawable.ic_phone_android;
            case DashboardCardOrderRepository.CARD_WATCH_STATUS:
                return R.drawable.ic_watch;
            case DashboardCardOrderRepository.CARD_PACKAGE_TRANSFER:
            default:
                return R.drawable.ic_apk;
        }
    }

    private int resolveTitleRes(String cardId) {
        switch (cardId) {
            case DashboardCardOrderRepository.CARD_PHONE_ADB:
                return R.string.reorder_card_phone;
            case DashboardCardOrderRepository.CARD_WATCH_STATUS:
                return R.string.reorder_card_watch;
            case DashboardCardOrderRepository.CARD_PACKAGE_TRANSFER:
            default:
                return R.string.reorder_card_transfer;
        }
    }

    static final class ViewHolder extends RecyclerView.ViewHolder {
        final ImageView dragHandle;
        final ImageView iconCard;
        final TextView textTitle;
        final ImageButton btnMoveUp;
        final ImageButton btnMoveDown;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            dragHandle = itemView.findViewById(R.id.imageDragHandle);
            iconCard = itemView.findViewById(R.id.imageReorderCardIcon);
            textTitle = itemView.findViewById(R.id.textReorderCardTitle);
            btnMoveUp = itemView.findViewById(R.id.btnMoveCardUp);
            btnMoveDown = itemView.findViewById(R.id.btnMoveCardDown);
        }
    }
}
