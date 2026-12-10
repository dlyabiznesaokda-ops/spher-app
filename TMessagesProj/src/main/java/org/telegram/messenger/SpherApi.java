
package org.telegram.messenger;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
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

    public static void createMultiUserChat(String token, String endpoint, String title,
                                           java.util.List<String> memberNumbers,
                                           ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("title", title == null ? "" : title.trim());
                org.json.JSONArray members = new org.json.JSONArray();
                if (memberNumbers != null) {
                    for (String number : memberNumbers) members.put(number);
                }
                payload.put("member_spher_numbers", members);
                JSONObject result = authenticatedRequest(endpoint, "POST", token, payload);
                String id = result.optString("chat_id", "");
                if (id.isEmpty()) throw new Exception("Сервер не вернул ID чата Spher");
                mainHandler.post(() -> callback.onSuccess(id));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось создать чат Spher" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public interface ContactsCallback {
        void onSuccess(JSONArray contacts);
        void onError(String error);
    }

    public static void getSpherContacts(String token, ContactsCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject result = authenticatedRequest("/api/contacts", "GET", token, null);
                JSONArray contacts = result.optJSONArray("items");
                if (contacts == null) contacts = new JSONArray();
                JSONArray response = contacts;
                mainHandler.post(() -> callback.onSuccess(response));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось загрузить контакты Spher" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void addSpherContact(String token, String number, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("spher_number", number == null ? "" : number.trim());
                JSONObject result = authenticatedRequest("/api/contacts", "POST", token, payload);
                String saved = result.optString("spher_number", number == null ? "" : number);
                mainHandler.post(() -> callback.onSuccess(saved));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось сохранить контакт Spher" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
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
                            item.optString("sender_id"), item.optString("body"), item.optString("created_at"),
                            item.optBoolean("is_mine", false)));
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


    // SpherAuthBot delivers one-time codes to the Telegram account linked to this phone.
    public static void requestAuthCode(String phone, AuthCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("phone", phone == null ? "" : phone.trim());
                JSONObject result = authenticatedRequest("/api/auth/phone/request", "POST", "", payload);
                SpherAuthData data = new SpherAuthData("", 0, null, "");
                mainHandler.post(() -> callback.onSuccess(data));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось запросить код" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void verifyAuthCode(String phone, String code, String displayName, AuthCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("phone", phone == null ? "" : phone.trim());
                payload.put("code", code == null ? "" : code.trim());
                if (displayName != null && !displayName.trim().isEmpty()) {
                    payload.put("display_name", displayName.trim());
                }
                JSONObject result = authenticatedRequest("/api/auth/phone/verify", "POST", "", payload);
                SpherAuthData data = new SpherAuthData(
                        result.optString("spher_number", result.optString("user_id", "")),
                        result.optLong("stars_balance", 0),
                        result.optString("premium_until", null),
                        result.optString("session_token", "")
                );
                mainHandler.post(() -> callback.onSuccess(data));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось войти в Spher" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static String getSavedSessionToken() {
        try {
            if (ApplicationLoader.applicationContext == null) return "";
            return ApplicationLoader.applicationContext.getSharedPreferences("spher_auth", 0)
                    .getString("session_token", "");
        } catch (Exception e) {
            return "";
        }
    }

    public static boolean hasSession() {
        return !getSavedSessionToken().trim().isEmpty();
    }

    public interface SessionsCallback {
        void onSuccess(JSONArray sessions);
        void onError(String error);
    }

    public static void getActiveSessions(String token, SessionsCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject result = authenticatedRequest("/api/auth/sessions", "GET", token, null);
                JSONArray sessions = result.optJSONArray("items");
                if (sessions == null) sessions = new JSONArray();
                JSONArray response = sessions;
                mainHandler.post(() -> callback.onSuccess(response));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось загрузить активные сеансы" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public interface ProfileCallback {
        void onSuccess(JSONObject profile);
        void onError(String error);
    }

    public interface FoldersCallback {
        void onSuccess(JSONArray folders);
        void onError(String error);
    }

    public static void getChatFolders(String token, FoldersCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject result = authenticatedRequest("/api/chat-folders", "GET", token, null);
                JSONArray folders = result.optJSONArray("items");
                if (folders == null) folders = new JSONArray();
                JSONArray response = folders;
                mainHandler.post(() -> callback.onSuccess(response));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось загрузить папки" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void createChatFolder(String token, String title, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("title", title == null ? "" : title.trim());
                JSONObject result = authenticatedRequest("/api/chat-folders", "POST", token, payload);
                mainHandler.post(() -> callback.onSuccess(result.optString("id", "")));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось создать папку" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void updateChatFolder(String token, String folderId, String title, JSONArray chatIds, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                if (title != null) payload.put("title", title.trim());
                if (chatIds != null) payload.put("chat_ids", chatIds);
                authenticatedRequest("/api/chat-folders/" + folderId, "PUT", token, payload);
                mainHandler.post(() -> callback.onSuccess(folderId));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось сохранить папку" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void deleteChatFolder(String token, String folderId, ActionCallback callback) {
        executor.execute(() -> {
            try {
                authenticatedRequest("/api/chat-folders/" + folderId, "DELETE", token, null);
                mainHandler.post(() -> callback.onSuccess(folderId));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось удалить папку" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void createInviteLink(String token, String chatId, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject result = authenticatedRequest("/api/chats/" + chatId + "/invite", "POST", token, new JSONObject());
                String link = result.optString("invite_link", "");
                if (link.isEmpty()) throw new Exception("Сервер не вернул ссылку приглашения");
                mainHandler.post(() -> callback.onSuccess(link));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось создать ссылку" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void joinChatByInvite(String token, String inviteLink, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("invite_link", inviteLink == null ? "" : inviteLink.trim());
                JSONObject result = authenticatedRequest("/api/chats/join", "POST", token, payload);
                String id = result.optString("chat_id", "");
                if (id.isEmpty()) throw new Exception("Сервер не вернул ID чата");
                mainHandler.post(() -> callback.onSuccess(id));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось вступить в чат" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void getChatSettings(String token, String chatId, ProfileCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject result = authenticatedRequest("/api/chats/" + chatId + "/settings", "GET", token, null);
                mainHandler.post(() -> callback.onSuccess(result));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось загрузить настройки чата" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void updateChatSettings(String token, String chatId, String title, String description, ProfileCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("title", title == null ? "" : title.trim());
                payload.put("description", description == null ? "" : description.trim());
                JSONObject result = authenticatedRequest("/api/chats/" + chatId + "/settings", "PUT", token, payload);
                mainHandler.post(() -> callback.onSuccess(result));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось сохранить настройки чата" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void getMyProfile(String token, ProfileCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject result = authenticatedRequest("/api/profile", "GET", token, null);
                mainHandler.post(() -> callback.onSuccess(result));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось загрузить профиль" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void updateMyProfile(String token, String displayName, ProfileCallback callback) {
        updateMyProfile(token, displayName, null, callback);
    }

    public static void updateMyProfile(String token, String displayName, String bio, ProfileCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("display_name", displayName == null ? "" : displayName.trim());
                if (bio != null) payload.put("bio", bio.trim());
                JSONObject result = authenticatedRequest("/api/profile", "PUT", token, payload);
                mainHandler.post(() -> callback.onSuccess(result));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось сохранить профиль" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void checkSpherUsername(String token, String username, ProfileCallback callback) {
        executor.execute(() -> {
            try {
                String encoded = java.net.URLEncoder.encode(username == null ? "" : username.trim(), "UTF-8");
                JSONObject result = authenticatedRequest("/api/profile/username/check?username=" + encoded, "GET", token, null);
                if (!result.optBoolean("available", false)) {
                    throw new Exception(result.optString("error", "Этот username уже занят"));
                }
                mainHandler.post(() -> callback.onSuccess(result));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось проверить username" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void updateSpherUsername(String token, String username, ProfileCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("username", username == null ? "" : username.trim());
                JSONObject result = authenticatedRequest("/api/profile/username", "PUT", token, payload);
                mainHandler.post(() -> callback.onSuccess(result));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось сохранить username" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public interface StarsBalanceCallback {
        void onSuccess(long balance, String premiumUntil, String spherNumber);
        void onError(String error);
    }

    public interface StarsHistoryCallback {
        void onSuccess(java.util.List<JSONObject> items);
        void onError(String error);
    }

    public static void getStarsBalance(String token, StarsBalanceCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject result = authenticatedRequest("/api/stars/balance", "GET", token, null);
                long balance = result.optLong("stars_balance", 0);
                String premium = result.optString("premium_until", null);
                if ("null".equals(premium)) premium = null;
                String number = result.optString("spher_number", "");
                String finalPremium = premium;
                mainHandler.post(() -> callback.onSuccess(balance, finalPremium, number));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось получить баланс" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void getStarsHistory(String token, StarsHistoryCallback callback) {
        executor.execute(() -> {
            try {
                org.json.JSONArray array = authenticatedRequest("/api/stars/history?limit=50", "GET", token, null).optJSONArray("items");
                java.util.ArrayList<JSONObject> items = new java.util.ArrayList<>();
                if (array != null) {
                    for (int i = 0; i < array.length(); i++) items.add(array.getJSONObject(i));
                }
                mainHandler.post(() -> callback.onSuccess(items));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось получить историю" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void listGifts(String token, ActionCallback callback) {
        executor.execute(() -> {
            try {
                org.json.JSONArray array = authenticatedRequest("/api/gifts", "GET", token, null).optJSONArray("items");
                StringBuilder value = new StringBuilder();
                if (array != null) {
                    for (int i = 0; i < array.length(); i++) {
                        JSONObject gift = array.getJSONObject(i);
                        if (value.length() > 0) value.append("\n");
                        value.append(gift.optString("id", "")).append("|")
                                .append(gift.optString("name", "")).append("|")
                                .append(gift.optLong("price_stars", 0));
                    }
                }
                String result = value.toString();
                mainHandler.post(() -> callback.onSuccess(result));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось загрузить подарки" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void listNftDrops(String token, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject result = authenticatedRequest("/api/nft-drops", "GET", token, null);
                String value = result.toString();
                mainHandler.post(() -> callback.onSuccess(value));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось загрузить NFT-маркет" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void claimNftDrop(String token, String dropId, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject result = authenticatedRequest("/api/nft-drops/" + dropId + "/claim", "POST", token, new JSONObject());
                String value = result.optString("title", "NFT получен");
                mainHandler.post(() -> callback.onSuccess(value));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось получить NFT" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void transferStars(String token, String peerNumber, long amount, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("peer_spher_number", peerNumber == null ? "" : peerNumber.trim());
                payload.put("amount", amount);
                JSONObject result = authenticatedRequest("/api/stars/transfer", "POST", token, payload);
                String balance = String.valueOf(result.optLong("stars_balance", 0));
                mainHandler.post(() -> callback.onSuccess(balance));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось перевести Spher Stars" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

    public static void sendGift(String token, String peerNumber, long giftId, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("peer_spher_number", peerNumber == null ? "" : peerNumber.trim());
                payload.put("gift_id", giftId);
                JSONObject result = authenticatedRequest("/api/gifts/send", "POST", token, payload);
                String balance = String.valueOf(result.optLong("stars_balance", 0));
                mainHandler.post(() -> callback.onSuccess(balance));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Не удалось отправить подарок" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        });
    }

}
