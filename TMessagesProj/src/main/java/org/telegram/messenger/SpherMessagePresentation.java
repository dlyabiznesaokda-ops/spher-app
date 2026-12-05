package org.telegram.messenger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Presentation-only adapter for Spher messages.
 *
 * Keeps Spher identifiers opaque and deliberately does not manufacture
 * Telegram TLRPC.Message or MessageObject instances.
 */
public final class SpherMessagePresentation {
    public final String id;
    public final String chatId;
    public final String senderId;
    public final String text;
    public final long timestampMillis;
    public final boolean outgoing;

    private SpherMessagePresentation(SpherMessage message, String currentAccountId) {
        id = safe(message.id);
        chatId = safe(message.chatId);
        senderId = safe(message.senderId);
        text = safe(message.text);
        timestampMillis = SpherDialogRepository.parseTimestampMillis(message.createdAt);
        outgoing = !senderId.isEmpty() && senderId.equals(safe(currentAccountId));
    }

    public static List<SpherMessagePresentation> from(
            List<SpherMessage> messages, String currentAccountId) {
        ArrayList<SpherMessagePresentation> result = new ArrayList<>();
        if (messages != null) {
            for (SpherMessage message : messages) {
                if (message != null && !safe(message.id).isEmpty()) {
                    result.add(new SpherMessagePresentation(message, currentAccountId));
                }
            }
        }
        Collections.sort(result, Comparator.comparingLong(item -> item.timestampMillis));
        return result;
    }

    private static String safe(String value) {
        return value == null || "null".equals(value) ? "" : value;
    }
}
