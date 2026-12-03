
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

    private static JSONObject parseApiJson(String body, int status, String endpoint) throws Exception {
        String value = body == null ? "" : body.trim();
        if (value.isEmpty()) {
            throw new Exception("Пустой ответ Spher API (HTTP " + status + ", " + endpoint + ")");
        }
        if (value.startsWith("<") || value.regionMatches(true, 0, "<!doctype", 0, 9)
                || value.regionMatches(true, 0, "<html", 0, 5)) {
            throw new Exception("Spher API вернул HTML вместо JSON (HTTP " + status + ", " + endpoint + "). Проверь маршрут API и работу Render.");
        }
        try {
            return new JSONObject(value);
        } catch (org.json.JSONException error) {
            throw new Exception("Некорректный JSON от Spher API (HTTP " + status + ", " + endpoint + ")");
        }
    }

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
                        parseApiJson(response.toString(), responseCode, "/api/user/" + userId);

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
                JSONObject json = parseApiJson(body.toString(), status, "/api/auth");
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

    /** Запрос кода по телефону (собственная авторизация Spher) */
    public static void requestAuthCode(String phone, AuthCallback callback) {
        executor.execute(() -> {
            HttpURLConnection connection = null;
            try {
                URL url = new URL(BASE_URL + "/api/auth/request-code");
                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("POST");
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(15000);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setRequestProperty("Accept", "application/json");
                JSONObject payload = new JSONObject();
                payload.put("phone", phone == null ? "" : phone.trim());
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
                JSONObject json = parseApiJson(body.toString(), status, "/api/auth/request-code");
                if (status < 200 || status >= 300 || !json.optBoolean("success", false)) {
                    throw new Exception(json.optString("error", "Не удалось запросить код"));
                }
                String debugCode = json.optString("debug_code", null);
                if (debugCode != null && !debugCode.isEmpty()) {
                    mainHandler.post(() -> callback.onError("DEBUG_CODE:" + debugCode));
                } else {
                    mainHandler.post(() -> callback.onSuccess(new SpherAuthData(null, 0, null, null)));
                }
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Ошибка соединения" : e.getMessage()));
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
    }

    /** Проверка кода + регистрация/вход */
    public static void verifyAuthCode(String phone, String code, String displayName, AuthCallback callback) {
        executor.execute(() -> {
            HttpURLConnection connection = null;
            try {
                URL url = new URL(BASE_URL + "/api/auth/verify-code");
                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("POST");
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(15000);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setRequestProperty("Accept", "application/json");
                JSONObject payload = new JSONObject();
                payload.put("phone", phone == null ? "" : phone.trim());
                payload.put("code", code == null ? "" : code.trim());
                if (displayName != null && !displayName.isEmpty()) payload.put("display_name", displayName);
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
                JSONObject json = parseApiJson(body.toString(), status, "/api/auth/verify-code");
                if (status < 200 || status >= 300 || !json.optBoolean("success", false)) {
                    throw new Exception(json.optString("error", "Не удалось войти"));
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

    public interface ChatsCallback { void onSuccess(java.util.List<SpherChat> chats); void onError(String error); }
    public interface MessagesCallback { void onSuccess(java.util.List<SpherMessage> messages); void onError(String error); }
    public interface ActionCallback { void onSuccess(String value); void onError(String error); }

    private static JSONObject authenticatedRequest(String path, String method, String token, JSONObject payload) throws Exception {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(BASE_URL + path);
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod(method);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            if (payload != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (java.io.OutputStream output = connection.getOutputStream()) {
                    output.write(payload.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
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
            JSONObject json = parseApiJson(body.toString(), status, path);
            if (status < 200 || status >= 300 || !json.optBoolean("success", status >= 200 && status < 300)) {
                throw new Exception(json.optString("error", "Ошибка Spher API (" + status + ")"));
            }
            return json;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    public static void getChats(String token, ChatsCallback callback) {
        executor.execute(() -> {
            try {
                org.json.JSONArray array = authenticatedRequest("/api/chats", "GET", token, null).optJSONArray("items");
                java.util.ArrayList<SpherChat> chats = new java.util.ArrayList<>();
                if (array != null) for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.getJSONObject(i);
                    chats.add(new SpherChat(item.optString("id"), item.optString("chat_type"),
                            item.optString("title", ""), item.optString("peer_spher_number", ""),
                            item.optString("last_message", ""), item.optString("last_message_at", "")));
                }
                mainHandler.post(() -> callback.onSuccess(chats));
            } catch (Exception e) { mainHandler.post(() -> callback.onError(e.getMessage())); }
        });
    }

    public static void createDirectChat(String token, String peerNumber, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("peer_spher_number", peerNumber);
                JSONObject result = authenticatedRequest("/api/chats/direct", "POST", token, payload);
                String id = result.optString("chat_id", "");
                mainHandler.post(() -> callback.onSuccess(id));
            } catch (Exception e) { mainHandler.post(() -> callback.onError(e.getMessage())); }
        });
    }

    public static void getMessages(String token, String chatId, MessagesCallback callback) {
        executor.execute(() -> {
            try {
                org.json.JSONArray array = authenticatedRequest("/api/chats/" + chatId + "/messages?limit=100", "GET", token, null).optJSONArray("items");
                java.util.ArrayList<SpherMessage> messages = new java.util.ArrayList<>();
                if (array != null) for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.getJSONObject(i);
                    messages.add(new SpherMessage(item.optString("id"), item.optString("chat_id"),
                            item.optString("sender_id"), item.optString("body"), item.optString("created_at")));
                }
                mainHandler.post(() -> callback.onSuccess(messages));
            } catch (Exception e) { mainHandler.post(() -> callback.onError(e.getMessage())); }
        });
    }

    public static void sendMessage(String token, String chatId, String text, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("text", text);
                JSONObject result = authenticatedRequest("/api/chats/" + chatId + "/messages", "POST", token, payload);
                JSONObject message = result.optJSONObject("message");
                String id = message == null ? "" : message.optString("id", "");
                mainHandler.post(() -> callback.onSuccess(id));
            } catch (Exception e) { mainHandler.post(() -> callback.onError(e.getMessage())); }
        });
    }

    public static void searchSpherUsers(String token, String query, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject result = authenticatedRequest("/api/users/search?q=" + java.net.URLEncoder.encode(query, "UTF-8"), "GET", token, null);
                org.json.JSONArray items = result.optJSONArray("items");
                StringBuilder numbers = new StringBuilder();
                if (items != null) for (int i = 0; i < items.length(); i++) {
                    if (i > 0) numbers.append(",");
                    numbers.append(items.getJSONObject(i).optString("spher_number"));
                }
                String value = numbers.toString();
                mainHandler.post(() -> callback.onSuccess(value));
            } catch (Exception e) { mainHandler.post(() -> callback.onError(e.getMessage())); }
        });
    }

    public interface StarsBalanceCallback {
        void onSuccess(long balance, String premiumUntil, String spherNumber);
        void onError(String error);
    }

    public interface StarsHistoryCallback {
        void onSuccess(java.util.List<org.json.JSONObject> items);
        void onError(String error);
    }

    public static void getStarsBalance(String token, StarsBalanceCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject json = authenticatedRequest("/api/stars/balance", "GET", token, null);
                mainHandler.post(() -> callback.onSuccess(
                        json.optLong("stars_balance", 0),
                        json.optString("premium_until", null),
                        json.optString("spher_number", "")));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Ошибка" : e.getMessage()));
            }
        });
    }

    public static void getStarsHistory(String token, StarsHistoryCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject json = authenticatedRequest("/api/stars/history?limit=50", "GET", token, null);
                org.json.JSONArray arr = json.optJSONArray("items");
                java.util.ArrayList<org.json.JSONObject> items = new java.util.ArrayList<>();
                if (arr != null) for (int i = 0; i < arr.length(); i++) items.add(arr.getJSONObject(i));
                mainHandler.post(() -> callback.onSuccess(items));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Ошибка" : e.getMessage()));
            }
        });
    }

    public static void transferStars(String token, String peerSpherNumber, long amount, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("peer_spher_number", peerSpherNumber);
                payload.put("amount", amount);
                JSONObject json = authenticatedRequest("/api/stars/transfer", "POST", token, payload);
                mainHandler.post(() -> callback.onSuccess(String.valueOf(json.optLong("stars_balance", 0))));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Ошибка перевода" : e.getMessage()));
            }
        });
    }

    public static void listGifts(String token, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject json = authenticatedRequest("/api/gifts", "GET", token, null);
                org.json.JSONArray arr = json.optJSONArray("items");
                StringBuilder sb = new StringBuilder();
                if (arr != null) for (int i = 0; i < arr.length(); i++) {
                    org.json.JSONObject g = arr.getJSONObject(i);
                    if (i > 0) sb.append("\n");
                    sb.append(g.optString("id")).append("|").append(g.optString("name")).append("|").append(g.optLong("price_stars", 0));
                }
                mainHandler.post(() -> callback.onSuccess(sb.toString()));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Ошибка" : e.getMessage()));
            }
        });
    }

    public static void sendGift(String token, String peerSpherNumber, long giftId, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("peer_spher_number", peerSpherNumber);
                payload.put("gift_id", giftId);
                JSONObject json = authenticatedRequest("/api/gifts/send", "POST", token, payload);
                mainHandler.post(() -> callback.onSuccess(String.valueOf(json.optLong("stars_balance", 0))));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Ошибка подарка" : e.getMessage()));
            }
        });
    }


}
