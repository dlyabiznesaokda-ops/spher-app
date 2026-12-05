package org.telegram.messenger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Converts Spher API chat records into a UI-facing dialog model.
 *
 * Spher identifiers deliberately remain strings. This class must not create
 * TLRPC.Dialog objects or translate Spher IDs into Telegram peer IDs.
 */
public final class SpherDialogRepository {

    private SpherDialogRepository() {
    }

    public interface Callback {
        void onSuccess(List<DialogItem> dialogs);
        void onError(String error);
    }

    public static final class DialogItem {
        public final String spherChatId;
        public final String chatType;
        public final String title;
        public final String peerNumber;
        public final String lastMessage;
        public final String lastMessageAt;
        public final String lastMessageId;
        public final String lastMessageSenderId;
        public final int unreadCount;

        private DialogItem(SpherChat chat) {
            spherChatId = safe(chat.id);
            chatType = safe(chat.type);
            title = chat.getDisplayTitle();
            peerNumber = safe(chat.peerNumber);
            lastMessage = safe(chat.lastMessage);
            lastMessageAt = safe(chat.lastMessageAt);
            lastMessageId = safe(chat.lastMessageId);
            lastMessageSenderId = safe(chat.lastMessageSenderId);
            unreadCount = Math.max(0, chat.unreadCount);
        }
    }

    public static void load(String sessionToken, Callback callback) {
        if (callback == null) {
            return;
        }
        if (sessionToken == null || sessionToken.trim().isEmpty()) {
            callback.onError("Нет активной сессии Spher");
            return;
        }

        SpherApi.getChats(sessionToken, new SpherApi.ChatsCallback() {
            @Override
            public void onSuccess(List<SpherChat> chats) {
                ArrayList<DialogItem> result = new ArrayList<>();
                if (chats != null) {
                    for (SpherChat chat : chats) {
                        if (chat == null || safe(chat.id).isEmpty()) {
                            continue;
                        }
                        result.add(new DialogItem(chat));
                    }
                }

                // Compare instants, not timestamp strings: ISO-8601 values with
                // different UTC offsets are not necessarily lexically ordered.
                Collections.sort(result, new Comparator<DialogItem>() {
                    @Override
                    public int compare(DialogItem left, DialogItem right) {
                        return Long.compare(
                                parseTimestampMillis(right.lastMessageAt),
                                parseTimestampMillis(left.lastMessageAt)
                        );
                    }
                });
                callback.onSuccess(Collections.unmodifiableList(result));
            }

            @Override
            public void onError(String error) {
                callback.onError(error == null ? "Не удалось загрузить чаты Spher" : error);
            }
        });
    }

    /**
     * Parses an ISO-8601 timestamp into an epoch instant. Supports UTC Z,
     * explicit offsets, optional fractional seconds, and SQL-style spaces.
     * Invalid or missing timestamps sort as the oldest possible instant.
     */
    public static long parseTimestampMillis(String value) {
        if (value == null || value.trim().isEmpty()) {
            return Long.MIN_VALUE;
        }

        String normalized = value.trim().replace(' ', 'T');
        if (normalized.endsWith("Z") || normalized.endsWith("z")) {
            normalized = normalized.substring(0, normalized.length() - 1) + "+0000";
        } else if (normalized.matches(".*[+-]\\\\d{2}:\\\\d{2}$")) {
            normalized = normalized.substring(0, normalized.length() - 3)
                    + normalized.substring(normalized.length() - 2);
        }

        String[] patterns = {
                "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
                "yyyy-MM-dd'T'HH:mm:ss.SSZ",
                "yyyy-MM-dd'T'HH:mm:ss.SZ",
                "yyyy-MM-dd'T'HH:mm:ssZ",
                "yyyy-MM-dd'T'HH:mm:ss.SSS",
                "yyyy-MM-dd'T'HH:mm:ss.SS",
                "yyyy-MM-dd'T'HH:mm:ss.S"
        };
        for (String pattern : patterns) {
            java.text.SimpleDateFormat format =
                    new java.text.SimpleDateFormat(pattern, java.util.Locale.US);
            format.setLenient(false);
            format.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            java.text.ParsePosition position = new java.text.ParsePosition(0);
            java.util.Date date = format.parse(normalized, position);
            if (date != null && position.getIndex() == normalized.length()) {
                return date.getTime();
            }
        }
        return Long.MIN_VALUE;
    }

    private static String safe(String value) {
        return value == null || "null".equals(value) ? "" : value;
    }
}
