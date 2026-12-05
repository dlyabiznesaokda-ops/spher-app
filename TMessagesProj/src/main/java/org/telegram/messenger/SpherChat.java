package org.telegram.messenger;

public class SpherChat {
    public final String id;
    public final String type;
    public final String title;
    public final String peerNumber;
    public final String lastMessage;
    public final String lastMessageAt;
    public final String lastMessageId;
    public final String lastMessageSenderId;
    public final int unreadCount;

    public SpherChat(String id, String type, String title, String peerNumber, String lastMessage, String lastMessageAt) {
        this(id, type, title, peerNumber, lastMessage, lastMessageAt, "", "", 0);
    }

    public SpherChat(String id, String type, String title, String peerNumber, String lastMessage,
                     String lastMessageAt, String lastMessageId, String lastMessageSenderId, int unreadCount) {
        this.id = id;
        this.type = type;
        this.title = title;
        this.peerNumber = peerNumber;
        this.lastMessage = lastMessage;
        this.lastMessageAt = lastMessageAt;
        this.lastMessageId = lastMessageId;
        this.lastMessageSenderId = lastMessageSenderId;
        this.unreadCount = Math.max(0, unreadCount);
    }

    public String getDisplayTitle() {
        if (title != null && !title.isEmpty() && !"null".equals(title)) return title;
        if (peerNumber != null && !peerNumber.isEmpty() && !"null".equals(peerNumber)) return peerNumber;
        return "Чат Spher";
    }
}
