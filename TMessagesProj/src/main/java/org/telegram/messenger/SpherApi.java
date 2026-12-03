
package org.telegram.messenger;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SpherApi {

    private static final String BASE_URL =
            "https://spher-app.onrender.com";

    private static final ExecutorService executor =
            Executors.newFixedThreadPool(2);

    private static final Handler mainHandler =
            new Handler(Looper.getMainLooper());

    public interface UserDataCallback {
        void onSuccess(SpherUserData data);
        void onError(String error);
    }

    public static void getUserData(long userId,
                                   UserDataCallback callback) {

        executor.execute(() -> {
            HttpURLConnection connection = null;

            try {
                URL url = new URL(
                        BASE_URL + "/api/user/" + userId
                );

                connection = (HttpURLConnection)
                        url.openConnection();

                connection.setRequestMethod("GET");
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(10000);
                connection.setRequestProperty(
                        "Accept", "application/json"
                );

                int responseCode =
                        connection.getResponseCode();

                if (responseCode != 200) {
                    throw new Exception(
                            "HTTP error: " + responseCode
                    );
                }

                StringBuilder response = new StringBuilder();

                try (InputStream input =
                             connection.getInputStream();
                     BufferedReader reader =
                             new BufferedReader(
                                     new InputStreamReader(input)
                             )) {

                    String line;

                    while ((line = reader.readLine()) != null) {
                        response.append(line);
                    }
                }

                JSONObject json =
                        new JSONObject(response.toString());

                String badge = json.optString("badge", null);
                String status = json.optString(
                        "custom_status", null
                );

                if (badge != null && badge.equals("null")) {
                    badge = null;
                }

                if (status != null && status.equals("null")) {
                    status = null;
                }

                SpherUserData data =
                        new SpherUserData(badge, status);

                mainHandler.post(() ->
                        callback.onSuccess(data)
                );

            } catch (Exception e) {

                mainHandler.post(() ->
                        callback.onError(e.getMessage())
                );

            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
        });
    }

    public interface AuthCallback {
        void onSuccess(SpherAuthData data);
        void onError(String error);
    }

    public static void redeemAuthCode(String code, AuthCallback callback) {
        executor.execute(() -> {
            HttpURLConnection connection = null;
            try {
                URL url = new URL(BASE_URL + "/api/auth/redeem");
                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("POST");
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(15000);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setRequestProperty("Accept", "application/json");
                JSONObject payload = new JSONObject();
                payload.put("code", code == null ? "" : code.trim());
                try (java.io.OutputStream output = connection.getOutputStream()) {
                    output.write(payload.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                int status = connection.getResponseCode();
                InputStream stream = status >= 200 && status < 400 ? connection.getInputStream() : connection.getErrorStream();
                StringBuilder body = new StringBuilder();
                if (stream != null) {
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) body.append(line);
                    }
                }
                JSONObject json = new JSONObject(body.toString());
                if (status < 200 || status >= 300 || !json.optBoolean("success", false)) {
                    throw new Exception(json.optString("error", "Не удалось войти в Spher"));
                }
                SpherAuthData data = new SpherAuthData(
                        json.optString("spher_number", "+" + json.optString("user_id", "")),
                        json.optLong("stars_balance", 0),
                        json.optString("premium_until", null),
                        json.optString("session_token", "")
                );
                mainHandler.post(() -> callback.onSuccess(data));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Ошибка соединения" : e.getMessage()));
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
    }

    public static void getAuthSession(String sessionToken, AuthCallback callback) {
        executor.execute(() -> {
            HttpURLConnection connection = null;
            try {
                URL url = new URL(BASE_URL + "/api/auth/me");
                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(15000);
                connection.setRequestProperty("Accept", "application/json");
                connection.setRequestProperty("Authorization", "Bearer " + sessionToken);
                int status = connection.getResponseCode();
                InputStream stream = status >= 200 && status < 400 ? connection.getInputStream() : connection.getErrorStream();
                StringBuilder body = new StringBuilder();
                if (stream != null) {
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) body.append(line);
                    }
                }
                JSONObject json = new JSONObject(body.toString());
                if (status < 200 || status >= 300 || !json.optBoolean("success", false)) {
                    throw new Exception(json.optString("error", "Сессия Spher недействительна"));
                }
                SpherAuthData data = new SpherAuthData(
                        json.optString("spher_number", "+" + json.optString("user_id", "")),
                        json.optLong("stars_balance", 0),
                        json.optString("premium_until", null),
                        sessionToken
                );
                mainHandler.post(() -> callback.onSuccess(data));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Ошибка соединения" : e.getMessage()));
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
    }

}
