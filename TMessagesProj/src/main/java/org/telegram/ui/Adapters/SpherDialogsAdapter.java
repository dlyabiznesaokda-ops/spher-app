package org.telegram.ui.Adapters;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.SpherDialogRepository;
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
        void onSpherDialogSelected(String spherChatId, String title);
    }

    private final Context context;
    private final int currentAccount;
    private final Listener listener;
    private final ArrayList<SpherDialogRepository.DialogItem> items = new ArrayList<>();
    private final ArrayList<SpherDialogRepository.DialogItem> allItems = new ArrayList<>();
    private String filter = "";

    public SpherDialogsAdapter(Context context, int currentAccount, Listener listener) {
        this.context = context;
        this.currentAccount = currentAccount;
        this.listener = listener;
    }

    public void setItems(List<SpherDialogRepository.DialogItem> dialogs) {
        allItems.clear();
        if (dialogs != null) {
            allItems.addAll(dialogs);
        }
        applyFilter();
    }

    public void setFilter(String value) {
        filter = value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT);
        applyFilter();
    }

    private void applyFilter() {
        items.clear();
        for (SpherDialogRepository.DialogItem item : allItems) {
            String title = item.title == null ? "" : item.title.toLowerCase(java.util.Locale.ROOT);
            String preview = item.lastMessage == null ? "" : item.lastMessage.toLowerCase(java.util.Locale.ROOT);
            if (filter.isEmpty() || title.contains(filter) || preview.contains(filter)) {
                items.add(item);
            }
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
        DialogCell cell = new DialogCell(null, context, true, false, currentAccount, null);
        return new RecyclerView.ViewHolder(cell) { };
    }

    @Override
    public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
        SpherDialogRepository.DialogItem item = items.get(position);
        DialogCell cell = (DialogCell) holder.itemView;

        DialogCell.CustomDialog dialog = new DialogCell.CustomDialog();
        dialog.name = item.title == null ? "" : item.title;
        dialog.message = item.lastMessage == null ? "" : item.lastMessage;
        dialog.unread_count = item.unreadCount;
        dialog.date = parseUnixSeconds(item.lastMessageAt);
        cell.setDialog(dialog);
        String preview = item.lastMessage == null ? "" : item.lastMessage;
        cell.setContentDescription(item.title + (preview.isEmpty() ? "" : ", " + preview));
        cell.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                int currentPosition = holder.getBindingAdapterPosition();
                if (currentPosition != RecyclerView.NO_POSITION && listener != null) {
                    String chatId = getSpherChatId(currentPosition);
                    if (chatId != null) {
                        listener.onSpherDialogSelected(chatId, items.get(currentPosition).title);
                    }
                }
            }
        });
    }

    private static int parseUnixSeconds(String value) {
        if (value == null || value.trim().isEmpty()) {
            return 0;
        }

        String normalized = value.trim().replace(' ', 'T');
        // SimpleDateFormat's RFC-822 zone pattern expects +0000, while
        // ISO-8601 commonly supplies +00:00 or Z.
        if (normalized.endsWith("Z") || normalized.endsWith("z")) {
            normalized = normalized.substring(0, normalized.length() - 1) + "+0000";
        } else if (normalized.matches(".*[+-]\\\\d{2}:\\\\d{2}$")) {
            normalized = normalized.substring(0, normalized.length() - 3)
                    + normalized.substring(normalized.length() - 2);
        }

        String[] patterns = {
                "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
                "yyyy-MM-dd'T'HH:mm:ss.SZ",
                "yyyy-MM-dd'T'HH:mm:ssZ",
                "yyyy-MM-dd'T'HH:mm:ss.SSS",
                "yyyy-MM-dd'T'HH:mm:ss"
        };
        for (String pattern : patterns) {
            SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.US);
            format.setLenient(false);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            ParsePosition position = new ParsePosition(0);
            Date date = format.parse(normalized, position);
            if (date != null && position.getIndex() == normalized.length()) {
                return (int) (date.getTime() / 1000L);
            }
        }
        return 0;
    }
}
