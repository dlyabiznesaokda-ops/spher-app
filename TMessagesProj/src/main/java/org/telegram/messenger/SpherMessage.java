package org.telegram.messenger;

public class SpherMessage {
    public final String id;
    public final String chatId;
    public final String senderId;
    public final String text;
    public final String createdAt;
    public final String messageType;
    public final String attachmentId;
    public final String attachmentFileName;
    public final String attachmentMimeType;
    public final long attachmentFileSize;

    public SpherMessage(String id, String chatId, String senderId, String text, String createdAt) {
        this(id, chatId, senderId, text, createdAt, "text", "", "", "", 0);
    }

    public SpherMessage(String id, String chatId, String senderId, String text, String createdAt,
                        String messageType, String attachmentId, String attachmentFileName,
                        String attachmentMimeType, long attachmentFileSize) {
        this.id = id == null ? "" : id;
        this.chatId = chatId == null ? "" : chatId;
        this.senderId = senderId == null ? "" : senderId;
        this.text = text == null ? "" : text;
        this.createdAt = createdAt == null ? "" : createdAt;
        this.messageType = messageType == null ? "text" : messageType;
        this.attachmentId = attachmentId == null ? "" : attachmentId;
        this.attachmentFileName = attachmentFileName == null ? "" : attachmentFileName;
        this.attachmentMimeType = attachmentMimeType == null ? "" : attachmentMimeType;
        this.attachmentFileSize = Math.max(0, attachmentFileSize);
    }

    public boolean hasAttachment() {
        return !attachmentId.isEmpty();
    }
}
