package org.telegram.messenger;

public final class SpherContact {
    public final String userId;
    public final String spherNumber;
    public final String username;

    public SpherContact(String userId, String spherNumber, String username) {
        this.userId = userId == null ? "" : userId;
        this.spherNumber = spherNumber == null ? "" : spherNumber;
        this.username = username == null ? "" : username;
    }

    public String getDisplayName() {
        return username.isEmpty() ? spherNumber : username;
    }
}
