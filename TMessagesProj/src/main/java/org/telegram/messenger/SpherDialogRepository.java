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

                // API timestamps are ISO-8601 strings, so reverse lexical
                // ordering keeps the newest conversations at the top.
                Collections.sort(result, new Comparator<DialogItem>() {
                    @Override
                    public int compare(DialogItem left, DialogItem right) {
                        return right.lastMessageAt.compareTo(left.lastMessageAt);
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

    private static String safe(String value) {
        return value == null || "null".equals(value) ? "" : value;
    }
}
