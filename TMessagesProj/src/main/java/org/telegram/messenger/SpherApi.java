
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

    // Every Spher login method must return the same identity/session contract.
    // user_id is the internal database ID; spher_number is only the public display number.
    private static SpherAuthData parseAuthData(JSONObject json, String fallbackToken) throws Exception {
        String accountId = json.optString("user_id", "").trim();
        String publicNumber = json.optString("spher_number", "").trim();
        String sessionToken = json.optString("session_token", fallbackToken == null ? "" : fallbackToken).trim();
        if (accountId.isEmpty() || "null".equals(accountId) || !accountId.matches("\\d+")) {
            throw new Exception("Spher API не вернул корректный внутренний ID аккаунта");
        }
        if (sessionToken.isEmpty() || "null".equals(sessionToken)) {
            throw new Exception("Spher API не вернул токен сессии");
        }
        if (publicNumber.isEmpty() || "null".equals(publicNumber)) {
            publicNumber = "+" + accountId;
        }
        return new SpherAuthData(
                publicNumber,
                accountId,
                json.optLong("stars_balance", 0),
                json.optString("premium_until", null),
                sessionToken
        );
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
                SpherAuthData data = parseAuthData(json, null);
                mainHandler.post(() -> callback.onSuccess(data));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Ошибка соединения" : e.getMessage()));
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
    }

    private static JSONObject postPublicAuthJson(String path, JSONObject payload) throws Exception {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(BASE_URL + path);
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(15000);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", "application/json");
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
            JSONObject json = parseApiJson(body.toString(), status, path);
            if (status < 200 || status >= 300 || !json.optBoolean("success", false)) {
                throw new Exception(json.optString("error", "Ошибка авторизации Spher"));
            }
            return json;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    // Sends a one-time SMS through Spher's own backend and configured SMS provider.
    public static void requestPhoneCode(String phone, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("phone", phone == null ? "" : phone.trim());
                JSONObject result = postPublicAuthJson("/api/auth/phone/request", payload);
                String status = result.optString("status", "pending");
                mainHandler.post(() -> callback.onSuccess(status));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Не удалось отправить код" : e.getMessage()));
            }
        });
    }

    // Verifies the SMS code and returns a normal Spher session.
    public static void verifyPhoneCode(String phone, String code, AuthCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("phone", phone == null ? "" : phone.trim());
                payload.put("code", code == null ? "" : code.trim());
                JSONObject json = postPublicAuthJson("/api/auth/phone/verify", payload);
                // Keep phone verification on the same validated identity contract as every other Spher login.
                SpherAuthData data = parseAuthData(json, null);
                mainHandler.post(() -> callback.onSuccess(data));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Не удалось войти в Spher" : e.getMessage()));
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
                SpherAuthData data = parseAuthData(json, sessionToken);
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

    public interface ContactsCallback { void onSuccess(java.util.List<SpherContact> contacts); void onError(String error); }

    public static void getContacts(String token, ContactsCallback callback) {
        executor.execute(() -> {
            try {
                org.json.JSONArray array = authenticatedRequest("/api/contacts", "GET", token, null).optJSONArray("items");
                java.util.ArrayList<SpherContact> contacts = new java.util.ArrayList<>();
                if (array != null) for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.getJSONObject(i);
                    contacts.add(new SpherContact(item.optString("user_id"),
                            item.optString("spher_number"), item.optString("username", "")));
                }
                mainHandler.post(() -> callback.onSuccess(contacts));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Не удалось загрузить контакты" : e.getMessage()));
            }
        });
    }

    public static void addContact(String token, String number, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("spher_number", number == null ? "" : number.trim());
                JSONObject result = authenticatedRequest("/api/contacts", "POST", token, payload);
                JSONObject contact = result.optJSONObject("contact");
                String value = contact == null ? "" : contact.optString("spher_number", "");
                mainHandler.post(() -> callback.onSuccess(value));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Не удалось добавить контакт" : e.getMessage()));
            }
        });
    }

    public static void deleteContact(String token, String contactUserId, ActionCallback callback) {
        executor.execute(() -> {
            try {
                authenticatedRequest("/api/contacts/" + encodePathSegment(contactUserId), "DELETE", token, null);
                mainHandler.post(() -> callback.onSuccess(contactUserId));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Не удалось удалить контакт" : e.getMessage()));
            }
        });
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
                            item.optString("last_message", ""), item.optString("last_message_at", ""),
                            item.optString("last_message_id", ""), item.optString("last_message_sender_id", ""),
                            item.optInt("unread_count", 0)));
                }
                mainHandler.post(() -> callback.onSuccess(chats));
            } catch (Exception e) { mainHandler.post(() -> callback.onError(e.getMessage())); }
        });
    }

    public interface ChatMembersCallback {
        void onSuccess(java.util.List<SpherChatMember> members, String myRole, String myUserId);
        void onError(String error);
    }

    public static void getChatMembers(String token, String chatId, ChatMembersCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject result = authenticatedRequest("/api/chats/" + encodePathSegment(chatId) + "/members", "GET", token, null);
                org.json.JSONArray rows = result.optJSONArray("items");
                java.util.List<SpherChatMember> members = new java.util.ArrayList<>();
                if (rows != null) for (int i = 0; i < rows.length(); i++) {
                    JSONObject item = rows.optJSONObject(i);
                    if (item != null) members.add(new SpherChatMember(
                            item.optString("user_id", ""),
                            item.optString("spher_number", ""),
                            item.optString("username", ""),
                            item.optString("role", "member")));
                }
                String role = result.optString("my_role", "member");
                String myUserId = result.optString("my_user_id", "");
                mainHandler.post(() -> callback.onSuccess(members, role, myUserId));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Не удалось загрузить участников" : e.getMessage()));
            }
        });
    }

    public static void addChatMember(String token, String chatId, String spherNumber, ActionCallback callback) {
        JSONObject payload = new JSONObject();
        try { payload.put("spher_number", spherNumber); } catch (Exception ignored) {}
        executeChatMemberAction("/api/chats/" + encodePathSegment(chatId) + "/members", "POST", token, payload, "Не удалось добавить участника", callback);
    }

    public static void setChatMemberRole(String token, String chatId, String memberId, String role, ActionCallback callback) {
        JSONObject payload = new JSONObject();
        try { payload.put("role", role); } catch (Exception ignored) {}
        executeChatMemberAction("/api/chats/" + encodePathSegment(chatId) + "/members/" + encodePathSegment(memberId) + "/role", "POST", token, payload, "Не удалось изменить роль", callback);
    }

    public static void removeChatMember(String token, String chatId, String memberId, ActionCallback callback) {
        executeChatMemberAction("/api/chats/" + encodePathSegment(chatId) + "/members/" + encodePathSegment(memberId), "DELETE", token, null, "Не удалось удалить участника", callback);
    }

    private static void executeChatMemberAction(String path, String method, String token, JSONObject payload,
                                                String fallback, ActionCallback callback) {
        executor.execute(() -> {
            try {
                authenticatedRequest(path, method, token, payload);
                mainHandler.post(() -> callback.onSuccess(""));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? fallback : e.getMessage()));
            }
        });
    }

    public static void createGroup(String token, String title, java.util.List<String> memberNumbers, ActionCallback callback) {
        createMultiUserChat("/api/chats/group", token, title, memberNumbers, callback);
    }

    public static void createChannel(String token, String title, java.util.List<String> memberNumbers, ActionCallback callback) {
        createMultiUserChat("/api/chats/channel", token, title, memberNumbers, callback);
    }

    private static void createMultiUserChat(String path, String token, String title,
                                            java.util.List<String> memberNumbers, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("title", title == null ? "" : title.trim());
                org.json.JSONArray members = new org.json.JSONArray();
                if (memberNumbers != null) for (String number : memberNumbers) members.put(number);
                payload.put("member_spher_numbers", members);
                JSONObject result = authenticatedRequest(path, "POST", token, payload);
                String chatId = result.optString("chat_id", "");
                if (chatId.isEmpty()) throw new Exception("Spher API не вернул ID нового чата");
                mainHandler.post(() -> callback.onSuccess(chatId));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Не удалось создать чат" : e.getMessage()));
            }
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

    public static void markChatRead(String token, String chatId, String lastReadMessageId, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("last_read_message_id", lastReadMessageId);
                JSONObject result = authenticatedRequest("/api/chats/" + encodePathSegment(chatId) + "/read", "POST", token, payload);
                String value = result.optString("last_read_message_id", lastReadMessageId);
                mainHandler.post(() -> callback.onSuccess(value));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Не удалось отметить чат прочитанным" : e.getMessage()));
            }
        });
    }

    // Encode opaque Spher IDs as a single URL path segment.
    private static String encodePathSegment(String value) {
        try {
            return java.net.URLEncoder.encode(value == null ? "" : value, "UTF-8").replace("+", "%20");
        } catch (java.io.UnsupportedEncodingException impossible) {
            throw new IllegalStateException("UTF-8 encoding is not available", impossible);
        }
    }

    public static void getMessages(String token, String chatId, MessagesCallback callback) {
        executor.execute(() -> {
            try {
                org.json.JSONArray array = authenticatedRequest("/api/chats/" + encodePathSegment(chatId) + "/messages?limit=100", "GET", token, null).optJSONArray("items");
                java.util.ArrayList<SpherMessage> messages = new java.util.ArrayList<>();
                if (array != null) for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.getJSONObject(i);
                    messages.add(new SpherMessage(item.optString("id"), item.optString("chat_id"),
                            item.optString("sender_id"), item.optString("body"), item.optString("created_at"),
                            item.optString("message_type", "text"), item.optString("attachment_id", ""),
                            item.optString("attachment_file_name", ""), item.optString("attachment_mime_type", ""),
                            item.optLong("attachment_file_size", 0)));
                }
                mainHandler.post(() -> callback.onSuccess(messages));
            } catch (Exception e) { mainHandler.post(() -> callback.onError(e.getMessage())); }
        });
    }

    public interface AttachmentCallback {
        void onSuccess(String messageId, String attachmentId, String fileName, String mimeType);
        void onError(String error);
    }

    public interface AttachmentDownloadCallback {
        void onSuccess(byte[] data, String mimeType, String fileName);
        void onError(String error);
    }

    public static void uploadAttachment(String token, String chatId, String fileName, String mimeType,
                                        byte[] data, AttachmentCallback callback) {
        executor.execute(() -> {
            try {
                if (data == null || data.length == 0 || data.length > 4 * 1024 * 1024) {
                    throw new Exception("Максимальный размер файла — 4 МБ");
                }
                JSONObject payload = new JSONObject();
                payload.put("file_name", fileName == null ? "attachment" : fileName);
                payload.put("mime_type", mimeType == null ? "" : mimeType);
                payload.put("data_base64", android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP));
                JSONObject result = authenticatedRequest("/api/chats/" + encodePathSegment(chatId) + "/attachments", "POST", token, payload);
                JSONObject message = result.optJSONObject("message");
                JSONObject attachment = message == null ? null : message.optJSONObject("attachment");
                String messageId = message == null ? "" : message.optString("id", "");
                String attachmentId = attachment == null ? "" : attachment.optString("id", "");
                String actualName = attachment == null ? (fileName == null ? "attachment" : fileName) : attachment.optString("file_name", fileName);
                String actualMime = attachment == null ? (mimeType == null ? "" : mimeType) : attachment.optString("mime_type", mimeType);
                if (messageId.isEmpty() || attachmentId.isEmpty()) throw new Exception("Spher API вернул неполные данные файла");
                mainHandler.post(() -> callback.onSuccess(messageId, attachmentId, actualName, actualMime));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Не удалось отправить файл" : e.getMessage()));
            }
        });
    }

    public static String getAttachmentUrl(String chatId, String attachmentId) {
        return BASE_URL + "/api/chats/" + encodePathSegment(chatId) + "/attachments/" + encodePathSegment(attachmentId);
    }

    public static void downloadAttachment(String token, String chatId, String attachmentId,
                                          AttachmentDownloadCallback callback) {
        executor.execute(() -> {
            HttpURLConnection connection = null;
            try {
                String path = "/api/chats/" + encodePathSegment(chatId) + "/attachments/" + encodePathSegment(attachmentId);
                connection = (HttpURLConnection) new URL(BASE_URL + path).openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(30000);
                connection.setRequestProperty("Authorization", "Bearer " + token);
                int status = connection.getResponseCode();
                if (status < 200 || status >= 300) throw new Exception("Не удалось скачать файл (HTTP " + status + ")");
                java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
                try (InputStream input = connection.getInputStream()) {
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        if (output.size() + count > 4 * 1024 * 1024) throw new Exception("Файл превышает лимит 4 МБ");
                        output.write(buffer, 0, count);
                    }
                }
                String mime = connection.getContentType();
                String disposition = connection.getHeaderField("Content-Disposition");
                String name = "attachment";
                if (disposition != null && disposition.contains("filename*=")) {
                    String encoded = disposition.substring(disposition.indexOf("filename*=") + 10).replace("UTF-8''", "");
                    try { name = java.net.URLDecoder.decode(encoded, "UTF-8"); } catch (Exception ignored) {}
                }
                byte[] bytes = output.toByteArray();
                String finalName = name;
                mainHandler.post(() -> callback.onSuccess(bytes, mime, finalName));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage() == null ? "Не удалось скачать файл" : e.getMessage()));
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
    }

    public static void sendMessage(String token, String chatId, String text, ActionCallback callback) {
        executor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("text", text);
                JSONObject result = authenticatedRequest("/api/chats/" + encodePathSegment(chatId) + "/messages", "POST", token, payload);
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

}
