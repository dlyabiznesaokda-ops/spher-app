package org.telegram.ui.Adapters;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.SpherDialogRepository;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Cells.DialogCell;
import org.telegram.ui.Components.RecyclerListView;

import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Renders Spher conversations with Telegram's existing DialogCell visuals.
 *
 * Conversation identity stays in SpherDialogRepository.DialogItem as an
 * opaque String. It is never copied into DialogCell's numeric Telegram ID.
 */
public final class SpherDialogsAdapter extends RecyclerListView.SelectionAdapter {

    public interface Listener {
        void onSpherDialogSelected(String spherChatId);
    }

    private final Context context;
    private final BaseFragment parentFragment;
    private final int currentAccount;
    private final Listener listener;
    private final ArrayList<SpherDialogRepository.DialogItem> items = new ArrayList<>();

    public SpherDialogsAdapter(BaseFragment parentFragment, Context context,
                               int currentAccount, Listener listener) {
        this.parentFragment = parentFragment;
        this.context = context;
        this.currentAccount = currentAccount;
        this.listener = listener;
    }

    public void setItems(List<SpherDialogRepository.DialogItem> dialogs) {
        items.clear();
        if (dialogs != null) {
            items.addAll(dialogs);
        }
        notifyDataSetChanged();
    }

    public String getSpherChatId(int position) {
        if (position < 0 || position >= items.size()) {
            return null;
        }
        return items.get(position).spherChatId;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    @Override
    public boolean isEnabled(RecyclerView.ViewHolder holder) {
        int position = holder.getAdapterPosition();
        return position >= 0 && position < items.size();
    }

    @Override
    public int getItemViewType(int position) {
        return 0;
    }

    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
        DialogCell cell = new DialogCell(parentFragment, context, true, false, currentAccount, null);
        return new RecyclerView.ViewHolder(cell) { };
    }

    @Override
    public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
        SpherDialogRepository.DialogItem item = items.get(position);
        DialogCell cell = (DialogCell) holder.itemView;

        DialogCell.CustomDialog dialog = new DialogCell.CustomDialog();
        dialog.name = item.title;
        dialog.message = item.lastMessage;
        dialog.unread_count = item.unreadCount;
        dialog.date = parseUnixSeconds(item.lastMessageAt);
        cell.setDialog(dialog);
        cell.setContentDescription(item.title + (item.lastMessage.isEmpty() ? "" : ", " + item.lastMessage));
        cell.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                int currentPosition = holder.getBindingAdapterPosition();
                if (currentPosition != RecyclerView.NO_POSITION && listener != null) {
                    String chatId = getSpherChatId(currentPosition);
                    if (chatId != null) {
                        listener.onSpherDialogSelected(chatId);
                    }
                }
            }
        });
    }

    private static int parseUnixSeconds(String value) {
        if (value == null || value.isEmpty()) {
            return 0;
        }
        // Spher timestamps are ISO-8601. Parse the stable date/time prefix
        // without relying on newer Android java.time APIs.
        String normalized = value.length() >= 19 ? value.substring(0, 19) : value;
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        ParsePosition position = new ParsePosition(0);
        Date date = format.parse(normalized, position);
        return date == null || position.getIndex() != normalized.length()
                ? 0 : (int) (date.getTime() / 1000L);
    }
}
