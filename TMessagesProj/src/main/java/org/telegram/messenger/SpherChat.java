package org.telegram.messenger;

public class SpherChat {
    public final String id;
    public final String type;
    public final String title;
    public final String peerNumber;
    public final String lastMessage;
    public final String lastMessageAt;

    public SpherChat(String id, String type, String title, String peerNumber, String lastMessage, String lastMessageAt) {
        this.id = id;
        this.type = type;
        this.title = title;
        this.peerNumber = peerNumber;
        this.lastMessage = lastMessage;
        this.lastMessageAt = lastMessageAt;
    }

    public String getDisplayTitle() {
        if (title != null && !title.isEmpty() && !"null".equals(title)) return title;
        if (peerNumber != null && !peerNumber.isEmpty() && !"null".equals(peerNumber)) return peerNumber;
        return "Чат Spher";
    }
}
