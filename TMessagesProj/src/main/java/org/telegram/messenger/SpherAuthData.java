package org.telegram.messenger;

public class SpherAuthData {
    public final String userId;
    public final long starsBalance;
    public final String premiumUntil;
    public final String sessionToken;

    public SpherAuthData(String userId, long starsBalance, String premiumUntil, String sessionToken) {
        this.userId = userId;
        this.starsBalance = starsBalance;
        this.premiumUntil = premiumUntil;
        this.sessionToken = sessionToken;
    }
}
