package org.telegram.messenger;

public final class SpherChatMember {
    public final String userId;
    public final String spherNumber;
    public final String username;
    public final String role;

    public SpherChatMember(String userId, String spherNumber, String username, String role) {
        this.userId = userId == null ? "" : userId;
        this.spherNumber = spherNumber == null ? "" : spherNumber;
        this.username = username == null ? "" : username;
        this.role = role == null ? "member" : role;
    }

    public String getDisplayName() {
        return username.isEmpty() ? spherNumber : username;
    }

    public String getRoleLabel() {
        if ("owner".equals(role)) return "Создатель";
        if ("admin".equals(role)) return "Администратор";
        return "Участник";
    }
}
