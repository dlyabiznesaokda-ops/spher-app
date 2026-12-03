package org.telegram.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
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
import org.telegram.ui.Components.LayoutHelper;

import java.util.List;

/**
 * First native Spher chat UI. All chat data and messages are loaded from Spher's own API.
 */
public class SpherChatsActivity extends BaseFragment {
    private final String sessionToken;
    private final String chatId;
    private final String chatTitle;
    private LinearLayout content;
    private LinearLayout items;
    private EditText messageInput;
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
        actionBar.setBackButtonImage(org.telegram.messenger.R.drawable.ic_ab_back);
        actionBar.setTitle(chatId == null ? "Spher" : chatTitle);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) finishFragment();
            }
        });

        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        fragmentView = content;

        if (chatId == null) buildChatList(context);
        else buildConversation(context);
        return fragmentView;
    }

    private void buildChatList(Context context) {
        LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(10), AndroidUtilities.dp(12), AndroidUtilities.dp(10));
        EditText number = new EditText(context);
        number.setSingleLine(true);
        number.setHint("Номер Spher, например +222...");
        top.addView(number, new LinearLayout.LayoutParams(0, AndroidUtilities.dp(48), 1f));
        Button create = new Button(context);
        create.setText("Написать");
        top.addView(create, new LinearLayout.LayoutParams(AndroidUtilities.dp(112), AndroidUtilities.dp(48)));
        content.addView(top);
        ScrollView scroll = new ScrollView(context);
        items = new LinearLayout(context);
        items.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(items);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        create.setOnClickListener(v -> {
            String peer = number.getText() == null ? "" : number.getText().toString().trim();
            if (peer.isEmpty()) {
                Toast.makeText(context, "Введи номер Spher", Toast.LENGTH_SHORT).show();
                return;
            }
            SpherApi.createDirectChat(sessionToken, peer, new SpherApi.ActionCallback() {
                @Override public void onSuccess(String id) {
                    presentFragment(new SpherChatsActivity(sessionToken, id, peer), true);
                }
                @Override public void onError(String error) {
                    Toast.makeText(context, error, Toast.LENGTH_LONG).show();
                }
            });
        });
        loadChats();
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
                items.removeAllViews();
                if (chats.isEmpty()) addInfo("Пока нет чатов. Начни диалог по номеру Spher.");
                for (SpherChat chat : chats) {
                    TextView row = new TextView(getParentActivity());
                    row.setText(chat.getDisplayTitle() + "\n" + (chat.lastMessage == null || "null".equals(chat.lastMessage) ? "Нет сообщений" : chat.lastMessage));
                    row.setTextSize(16);
                    row.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
                    row.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(15), AndroidUtilities.dp(18), AndroidUtilities.dp(15));
                    row.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector), 0));
                    items.addView(row, new LinearLayout.LayoutParams(-1, -2));
                    View divider = new View(getParentActivity());
                    divider.setBackgroundColor(Theme.getColor(Theme.key_divider));
                    items.addView(divider, new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(0.5f)));
                    row.setOnClickListener(v -> presentFragment(new SpherChatsActivity(sessionToken, chat.id, chat.getDisplayTitle()), true));
                }
            }
            @Override public void onError(String error) {
                loading = false;
                if (items != null) {
                    items.removeAllViews();
                    addInfo(error == null ? "Не удалось загрузить чаты" : error);
                }
            }
        });
    }

    private void buildConversation(Context context) {
        ScrollView scroll = new ScrollView(context);
        items = new LinearLayout(context);
        items.setOrientation(LinearLayout.VERTICAL);
        items.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(8), AndroidUtilities.dp(12), AndroidUtilities.dp(8));
        scroll.addView(items);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout composer = new LinearLayout(context);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(6), AndroidUtilities.dp(8), AndroidUtilities.dp(6));
        messageInput = new EditText(context);
        messageInput.setHint("Сообщение");
        messageInput.setMinLines(1);
        messageInput.setMaxLines(4);
        composer.addView(messageInput, new LinearLayout.LayoutParams(0, -2, 1f));
        Button send = new Button(context);
        send.setText("Отправить");
        composer.addView(send, new LinearLayout.LayoutParams(-2, AndroidUtilities.dp(48)));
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
                    TextView bubble = new TextView(getParentActivity());
                    bubble.setText(message.text);
                    bubble.setTextSize(16);
                    bubble.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
                    bubble.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(9), AndroidUtilities.dp(12), AndroidUtilities.dp(9));
                    bubble.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(14), Theme.getColor(Theme.key_windowBackgroundGray)));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                    lp.bottomMargin = AndroidUtilities.dp(8);
                    items.addView(bubble, lp);
                }
            }
            @Override public void onError(String error) {
                if (items != null) {
                    items.removeAllViews();
                    addInfo(error == null ? "Не удалось загрузить сообщения" : error);
                }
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
        TextView label = new TextView(getParentActivity());
        label.setText(text);
        label.setTextSize(15);
        label.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        label.setGravity(Gravity.CENTER);
        label.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(28), AndroidUtilities.dp(20), AndroidUtilities.dp(28));
        items.addView(label, new LinearLayout.LayoutParams(-1, -2));
    }
}
