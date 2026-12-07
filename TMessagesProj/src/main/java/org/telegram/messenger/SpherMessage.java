package org.telegram.messenger;

public class SpherMessage {
    public final String id;
    public final String chatId;
    public final String senderId;
    public final String text;
    public final String createdAt;
    public final boolean mine;

    public SpherMessage(String id, String chatId, String senderId, String text, String createdAt) {
        this(id, chatId, senderId, text, createdAt, false);
    }

    public SpherMessage(String id, String chatId, String senderId, String text, String createdAt, boolean mine) {
        this.id = id;
        this.chatId = chatId;
        this.senderId = senderId;
        this.text = text;
        this.createdAt = createdAt;
        this.mine = mine;
    }
}
