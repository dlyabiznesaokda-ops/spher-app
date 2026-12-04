/*
 * Spher chat interface.
 * This project contains code derived from Telegram for Android and is distributed
 * under the applicable GNU GPL license. Spher-specific UI and API integration
 * are maintained separately from Telegram services.
 */
package org.telegram.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.SpherApi;
import org.telegram.messenger.SpherChat;
import org.telegram.messenger.SpherMessage;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Telegram-inspired Spher shell: familiar chat list, search, avatars,
 * floating compose action, bottom navigation and native theme colors.
 * All chat data continues to come from Spher's own API.
 */
public class SpherChatsActivity extends BaseFragment {
    private final String sessionToken;
    private final String chatId;
    private final String chatTitle;
    private LinearLayout content;
    private LinearLayout items;
    private EditText messageInput;
    private EditText searchInput;
    private final ArrayList<SpherChat> cachedChats = new ArrayList<>();
    private boolean loading;

    public SpherChatsActivity(String token) {
        this(token, null, "Чаты");
    }

    public SpherChatsActivity(String token, String id, String title) {
        sessionToken = token;
        chatId = id;
        chatTitle = title == null ? "Чат" : title;
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(chatId == null ? "Spher" : chatTitle);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) {
                if (id == -1) finishFragment();
            }
        });

        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        // Keep the Spher content comfortably readable on tablets and wide landscape windows.
        int screenWidthDp = context.getResources().getConfiguration().screenWidthDp;
        if (screenWidthDp >= 600) {
            int sideInset = AndroidUtilities.dp(Math.min(40, Math.max(20, (screenWidthDp - 560) / 8)));
            content.setPadding(sideInset, 0, sideInset, 0);
        }
        fragmentView = content;

        if (chatId == null) buildChatList(context);
        else buildConversation(context);
        return fragmentView;
    }

    private int color(int key, int fallback) {
        try { return Theme.getColor(key); } catch (Exception ignored) { return fallback; }
    }

    private GradientDrawable rounded(int fill, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(AndroidUtilities.dp(radiusDp));
        return d;
    }

    private TextView label(Context context, String text, int size, int textColor) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(textColor);
        return view;
    }

    private void buildChatList(Context context) {
        int primary = color(Theme.key_windowBackgroundWhiteBlackText, Color.BLACK);
        int secondary = color(Theme.key_windowBackgroundWhiteGrayText, 0xff888888);
        int surface = color(Theme.key_windowBackgroundGray, 0xfff2f2f2);

        LinearLayout searchWrap = new LinearLayout(context);
        searchWrap.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(8), AndroidUtilities.dp(16), AndroidUtilities.dp(8));
        searchInput = new EditText(context);
        searchInput.setSingleLine(true);
        searchInput.setTextSize(15);
        searchInput.setHint("Поиск");
        searchInput.setCompoundDrawablePadding(AndroidUtilities.dp(8));
        searchInput.setPadding(AndroidUtilities.dp(14), 0, AndroidUtilities.dp(14), 0);
        searchInput.setBackground(rounded(surface, 22));
        searchWrap.addView(searchInput, new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(42)));
        content.addView(searchWrap);

        FrameLayout listArea = new FrameLayout(context);
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        items = new LinearLayout(context);
        items.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(items, new ScrollView.LayoutParams(-1, -2));
        listArea.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        TextView compose = label(context, "+", 30, Color.WHITE);
        compose.setGravity(Gravity.CENTER);
        compose.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
        compose.setBackground(rounded(0xff3390ec, 30));
        compose.setElevation(AndroidUtilities.dp(6));
        FrameLayout.LayoutParams composeLp = new FrameLayout.LayoutParams(AndroidUtilities.dp(56), AndroidUtilities.dp(56), Gravity.RIGHT | Gravity.BOTTOM);
        composeLp.setMargins(0, 0, AndroidUtilities.dp(18), AndroidUtilities.dp(18));
        listArea.addView(compose, composeLp);
        compose.setOnClickListener(v -> showNewChatInput(context));
        content.addView(listArea, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout bottom = new LinearLayout(context);
        bottom.setGravity(Gravity.CENTER);
        bottom.setBackgroundColor(color(Theme.key_windowBackgroundWhite, Color.WHITE));
        bottom.setPadding(0, AndroidUtilities.dp(5), 0, AndroidUtilities.dp(5));
        bottom.addView(navItem(context, "Чаты", true, () -> {}), new LinearLayout.LayoutParams(0, AndroidUtilities.dp(52), 1f));
        bottom.addView(navItem(context, "Контакты", false, () -> Toast.makeText(context, "Контакты Spher подключим следующим этапом", Toast.LENGTH_SHORT).show()), new LinearLayout.LayoutParams(0, AndroidUtilities.dp(52), 1f));
        bottom.addView(navItem(context, "Настройки", false, () -> presentFragment(new ThemeActivity(0), true)), new LinearLayout.LayoutParams(0, AndroidUtilities.dp(52), 1f));
        content.addView(bottom);

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { renderChats(s == null ? "" : s.toString()); }
            @Override public void afterTextChanged(Editable e) {}
        });
        loadChats();
    }

    private View navItem(Context context, String title, boolean selected, Runnable action) {
        LinearLayout item = new LinearLayout(context);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        TextView glyph = label(context, title.equals("Чаты") ? "▤" : title.equals("Контакты") ? "◉" : "⚙", 19,
                selected ? 0xff3390ec : color(Theme.key_windowBackgroundWhiteGrayText, 0xff888888));
        TextView caption = label(context, title, 11,
                selected ? 0xff3390ec : color(Theme.key_windowBackgroundWhiteGrayText, 0xff888888));
        item.addView(glyph);
        item.addView(caption);
        item.setOnClickListener(v -> action.run());
        return item;
    }

    private void showNewChatInput(Context context) {
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(8), AndroidUtilities.dp(12), AndroidUtilities.dp(8));
        EditText number = new EditText(context);
        number.setSingleLine(true);
        number.setTextSize(14);
        number.setHint("Номер Spher: +222…");
        panel.addView(number, new LinearLayout.LayoutParams(0, AndroidUtilities.dp(48), 1f));
        TextView go = label(context, "Начать", 14, Color.WHITE);
        go.setGravity(Gravity.CENTER);
        go.setPadding(AndroidUtilities.dp(14), 0, AndroidUtilities.dp(14), 0);
        go.setBackground(rounded(0xff3390ec, 20));
        panel.addView(go, new LinearLayout.LayoutParams(-2, AndroidUtilities.dp(42)));
        content.addView(panel, 0);
        go.setOnClickListener(v -> {
            String peer = number.getText() == null ? "" : number.getText().toString().trim();
            if (peer.isEmpty()) {
                Toast.makeText(context, "Введи номер Spher", Toast.LENGTH_SHORT).show();
                return;
            }
            SpherApi.createDirectChat(sessionToken, peer, new SpherApi.ActionCallback() {
                @Override public void onSuccess(String id) { presentFragment(new SpherChatsActivity(sessionToken, id, peer), true); }
                @Override public void onError(String error) { Toast.makeText(context, error, Toast.LENGTH_LONG).show(); }
            });
        });
    }

    private void loadChats() {
        if (loading || items == null) return;
        loading = true;
        items.removeAllViews();
        addInfo("Загружаем чаты…");
        SpherApi.getChats(sessionToken, new SpherApi.ChatsCallback() {
            @Override public void onSuccess(List<SpherChat> chats) {
                loading = false;
                if (items == null) return;
                cachedChats.clear();
                cachedChats.addAll(chats);
                renderChats(searchInput == null || searchInput.getText() == null ? "" : searchInput.getText().toString());
            }
            @Override public void onError(String error) {
                loading = false;
                if (items != null) { items.removeAllViews(); addInfo(error == null ? "Не удалось загрузить чаты" : error); }
            }
        });
    }

    private void renderChats(String query) {
        if (items == null || getParentActivity() == null) return;
        items.removeAllViews();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        int primary = color(Theme.key_windowBackgroundWhiteBlackText, Color.BLACK);
        int secondary = color(Theme.key_windowBackgroundWhiteGrayText, 0xff888888);
        int divider = color(Theme.key_divider, 0xffdddddd);
        int shown = 0;
        for (SpherChat chat : cachedChats) {
            String title = chat.getDisplayTitle();
            String preview = chat.lastMessage == null || "null".equals(chat.lastMessage) ? "Нет сообщений" : chat.lastMessage;
            if (!q.isEmpty() && !title.toLowerCase(Locale.ROOT).contains(q) && !preview.toLowerCase(Locale.ROOT).contains(q)) continue;
            shown++;
            LinearLayout row = new LinearLayout(getParentActivity());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(9), AndroidUtilities.dp(14), AndroidUtilities.dp(9));
            TextView avatar = label(getParentActivity(), initials(title), 18, Color.WHITE);
            avatar.setGravity(Gravity.CENTER);
            avatar.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            avatar.setBackground(rounded(avatarColor(title), 28));
            row.addView(avatar, new LinearLayout.LayoutParams(AndroidUtilities.dp(52), AndroidUtilities.dp(52)));

            LinearLayout textCol = new LinearLayout(getParentActivity());
            textCol.setOrientation(LinearLayout.VERTICAL);
            textCol.setPadding(AndroidUtilities.dp(12), 0, 0, 0);
            TextView name = label(getParentActivity(), title, 16, primary);
            name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            TextView last = label(getParentActivity(), preview, 14, secondary);
            last.setMaxLines(1);
            last.setEllipsize(android.text.TextUtils.TruncateAt.END);
            textCol.addView(name);
            LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(-1, -2);
            previewLp.topMargin = AndroidUtilities.dp(4);
            textCol.addView(last, previewLp);
            row.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1f));
            row.setBackground(Theme.createSelectorDrawable(color(Theme.key_listSelector, 0x11000000), 0));
            items.addView(row, new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(72)));
            View line = new View(getParentActivity());
            line.setBackgroundColor(divider);
            LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(0.5f));
            lineLp.leftMargin = AndroidUtilities.dp(78);
            items.addView(line, lineLp);
            row.setOnClickListener(v -> presentFragment(new SpherChatsActivity(sessionToken, chat.id, title), true));
        }
        if (shown == 0) addInfo(q.isEmpty() ? "Пока нет чатов. Нажми +, чтобы начать диалог." : "Ничего не найдено.");
    }

    private String initials(String title) {
        if (title == null || title.trim().isEmpty()) return "S";
        String[] words = title.trim().split("\\s+");
        return words.length > 1 ? (words[0].substring(0, 1) + words[1].substring(0, 1)).toUpperCase(Locale.ROOT)
                : title.substring(0, 1).toUpperCase(Locale.ROOT);
    }

    private int avatarColor(String value) {
        int[] colors = {0xff3390ec, 0xffe17076, 0xff50a88b, 0xffa875d1, 0xffd69b43, 0xff4c9eae};
        return colors[Math.abs(value == null ? 0 : value.hashCode()) % colors.length];
    }

    private void buildConversation(Context context) {
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        items = new LinearLayout(context);
        items.setOrientation(LinearLayout.VERTICAL);
        items.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(10), AndroidUtilities.dp(12), AndroidUtilities.dp(10));
        scroll.addView(items);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout composer = new LinearLayout(context);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(6), AndroidUtilities.dp(8), AndroidUtilities.dp(6));
        messageInput = new EditText(context);
        messageInput.setHint("Сообщение");
        messageInput.setTextSize(15);
        messageInput.setMinLines(1);
        messageInput.setMaxLines(4);
        messageInput.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(8), AndroidUtilities.dp(14), AndroidUtilities.dp(8));
        messageInput.setBackground(rounded(color(Theme.key_windowBackgroundGray, 0xffeeeeee), 22));
        composer.addView(messageInput, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView send = label(context, "➤", 22, Color.WHITE);
        send.setGravity(Gravity.CENTER);
        send.setBackground(rounded(0xff3390ec, 24));
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(AndroidUtilities.dp(46), AndroidUtilities.dp(46));
        sendLp.leftMargin = AndroidUtilities.dp(8);
        composer.addView(send, sendLp);
        content.addView(composer);
        send.setOnClickListener(v -> sendCurrentMessage(context));
        loadMessages();
    }

    private void loadMessages() {
        SpherApi.getMessages(sessionToken, chatId, new SpherApi.MessagesCallback() {
            @Override public void onSuccess(List<SpherMessage> messages) {
                if (items == null) return;
                items.removeAllViews();
                if (messages.isEmpty()) addInfo("Начни переписку — отправь первое сообщение.");
                for (SpherMessage message : messages) {
                    TextView bubble = label(getParentActivity(), message.text, 16,
                            color(Theme.key_windowBackgroundWhiteBlackText, Color.BLACK));
                    bubble.setPadding(AndroidUtilities.dp(13), AndroidUtilities.dp(9), AndroidUtilities.dp(13), AndroidUtilities.dp(9));
                    int availableWidthDp = getParentActivity().getResources().getConfiguration().screenWidthDp;
                    int bubbleMaxWidth = Math.max(240, Math.min(640, (int) (availableWidthDp * 0.68f)));
                    bubble.setMaxWidth(AndroidUtilities.dp(bubbleMaxWidth));
                    bubble.setBackground(rounded(color(Theme.key_chat_inBubble, color(Theme.key_windowBackgroundGray, 0xffeeeeee)), 17));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                    lp.gravity = Gravity.LEFT;
                    lp.bottomMargin = AndroidUtilities.dp(7);
                    items.addView(bubble, lp);
                }
            }
            @Override public void onError(String error) {
                if (items != null) { items.removeAllViews(); addInfo(error == null ? "Не удалось загрузить сообщения" : error); }
            }
        });
    }

    private void sendCurrentMessage(Context context) {
        String text = messageInput == null || messageInput.getText() == null ? "" : messageInput.getText().toString().trim();
        if (text.isEmpty()) return;
        messageInput.setEnabled(false);
        SpherApi.sendMessage(sessionToken, chatId, text, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String ignored) {
                if (messageInput == null) return;
                messageInput.setText("");
                messageInput.setEnabled(true);
                loadMessages();
            }
            @Override public void onError(String error) {
                if (messageInput != null) messageInput.setEnabled(true);
                Toast.makeText(context, error == null ? "Не удалось отправить сообщение" : error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void addInfo(String text) {
        if (items == null || getParentActivity() == null) return;
        TextView label = label(getParentActivity(), text, 14,
                color(Theme.key_windowBackgroundWhiteGrayText, 0xff888888));
        label.setGravity(Gravity.CENTER);
        label.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(28), AndroidUtilities.dp(20), AndroidUtilities.dp(28));
        items.addView(label, new LinearLayout.LayoutParams(-1, -2));
    }
}
