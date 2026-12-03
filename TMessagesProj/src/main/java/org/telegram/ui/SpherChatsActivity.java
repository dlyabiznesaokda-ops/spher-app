/*
 * Spher — Telegram-like UI, own backend only.
 * Derived from Telegram for Android (GPL). No Telegram servers for Spher chats.
 */
package org.telegram.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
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

public class SpherChatsActivity extends BaseFragment {
    private final String sessionToken;
    private final String chatId;
    private final String chatTitle;
    private LinearLayout content;
    private LinearLayout items;
    private LinearLayout bottomNav;
    private EditText messageInput;
    private EditText searchInput;
    private TextView emptyView;
    private final ArrayList<SpherChat> cachedChats = new ArrayList<>();
    private boolean loading;
    private int tab = 0; // 0 chats, 1 search, 2 stars hint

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
        if (chatId == null) {
            actionBar.createMenu().addItem(10, "Stars");
            actionBar.createMenu().addItem(11, "Новый");
        }
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) {
                if (id == -1) finishFragment();
                else if (id == 10) presentFragment(new SpherWalletActivity(sessionToken));
                else if (id == 11) showNewChatDialog();
            }
        });

        FrameLayout root = new FrameLayout(context);
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));
        fragmentView = root;

        if (chatId == null) {
            buildChatList(context);
            buildBottomNav(context, root);
        } else {
            buildConversation(context);
        }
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

    private void buildBottomNav(Context context, FrameLayout root) {
        bottomNav = new LinearLayout(context);
        bottomNav.setOrientation(LinearLayout.HORIZONTAL);
        bottomNav.setBackgroundColor(color(Theme.key_windowBackgroundWhite, Color.WHITE));
        bottomNav.setPadding(0, AndroidUtilities.dp(6), 0, AndroidUtilities.dp(10));
        bottomNav.setElevation(AndroidUtilities.dp(8));
        String[] titles = new String[]{"Чаты", "Поиск", "Stars", "Ещё"};
        for (int i = 0; i < titles.length; i++) {
            final int idx = i;
            TextView t = label(context, titles[i], 12, idx == 0 ? 0xff3390ec : color(Theme.key_windowBackgroundWhiteGrayText, 0xff888888));
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, AndroidUtilities.dp(8), 0, AndroidUtilities.dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            bottomNav.addView(t, lp);
            t.setOnClickListener(v -> {
                if (idx == 0) { /* already */ }
                else if (idx == 1) {
                    if (searchInput != null) {
                        searchInput.requestFocus();
                        AndroidUtilities.showKeyboard(searchInput);
                    }
                } else if (idx == 2) presentFragment(new SpherWalletActivity(sessionToken));
                else Toast.makeText(getParentActivity(), "Spher · свой сервер · свои аккаунты", Toast.LENGTH_SHORT).show();
            });
        }
        FrameLayout.LayoutParams navLp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        root.addView(bottomNav, navLp);
        content.setPadding(0, 0, 0, AndroidUtilities.dp(56));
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
        searchInput.setHint("Поиск по Spher");
        searchInput.setPadding(AndroidUtilities.dp(14), 0, AndroidUtilities.dp(14), 0);
        searchInput.setBackground(rounded(surface, 22));
        searchWrap.addView(searchInput, new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(42)));
        content.addView(searchWrap);

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                String q = s == null ? "" : s.toString().trim();
                if (q.length() >= 2) {
                    SpherApi.searchSpherUsers(sessionToken, q, new SpherApi.ActionCallback() {
                        @Override public void onSuccess(String value) {
                            items.removeAllViews();
                            if (TextUtils.isEmpty(value)) {
                                showEmpty("Никого не найдено");
                                return;
                            }
                            emptyView.setVisibility(View.GONE);
                            for (String num : value.split(",")) {
                                if (TextUtils.isEmpty(num)) continue;
                                addUserRow(context, num.trim());
                            }
                        }
                        @Override public void onError(String error) {
                            Toast.makeText(getParentActivity(), error, Toast.LENGTH_SHORT).show();
                        }
                    });
                } else {
                    renderChats(context, cachedChats);
                }
            }
        });

        FrameLayout listArea = new FrameLayout(context);
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        items = new LinearLayout(context);
        items.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(items, new ScrollView.LayoutParams(-1, -2));
        listArea.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        emptyView = label(context, "Загрузка чатов Spher…", 15, secondary);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(48), AndroidUtilities.dp(24), AndroidUtilities.dp(24));
        listArea.addView(emptyView, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));

        TextView compose = label(context, "✏️", 22, Color.WHITE);
        compose.setGravity(Gravity.CENTER);
        compose.setBackground(rounded(0xff3390ec, 28));
        compose.setElevation(AndroidUtilities.dp(6));
        FrameLayout.LayoutParams composeLp = new FrameLayout.LayoutParams(AndroidUtilities.dp(56), AndroidUtilities.dp(56), Gravity.RIGHT | Gravity.BOTTOM);
        composeLp.setMargins(0, 0, AndroidUtilities.dp(16), AndroidUtilities.dp(16));
        listArea.addView(compose, composeLp);
        compose.setOnClickListener(v -> showNewChatDialog());

        content.addView(listArea, new LinearLayout.LayoutParams(-1, 0, 1f));
        loadChats(context);
    }

    private void showEmpty(String text) {
        emptyView.setText(text);
        emptyView.setVisibility(View.VISIBLE);
    }

    private void addUserRow(Context context, String spherNumber) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(12), AndroidUtilities.dp(16), AndroidUtilities.dp(12));
        row.setBackgroundColor(Color.TRANSPARENT);
        TextView avatar = label(context, spherNumber.length() > 1 ? spherNumber.substring(spherNumber.length() - 2) : "S", 14, Color.WHITE);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(rounded(0xff3390ec, 24));
        row.addView(avatar, new LinearLayout.LayoutParams(AndroidUtilities.dp(48), AndroidUtilities.dp(48)));
        TextView title = label(context, spherNumber, 16, color(Theme.key_windowBackgroundWhiteBlackText, Color.BLACK));
        title.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(12), 0, 0);
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        row.setOnClickListener(v -> {
            SpherApi.createDirectChat(sessionToken, spherNumber, new SpherApi.ActionCallback() {
                @Override public void onSuccess(String chatIdCreated) {
                    presentFragment(new SpherChatsActivity(sessionToken, chatIdCreated, spherNumber));
                }
                @Override public void onError(String error) {
                    Toast.makeText(getParentActivity(), error, Toast.LENGTH_LONG).show();
                }
            });
        });
        items.addView(row);
    }

    private void renderChats(Context context, List<SpherChat> chats) {
        items.removeAllViews();
        if (chats == null || chats.isEmpty()) {
            showEmpty("Пока нет чатов\nНажми ✏️ или «Новый» — найди пользователя Spher");
            return;
        }
        emptyView.setVisibility(View.GONE);
        for (SpherChat chat : chats) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(10), AndroidUtilities.dp(16), AndroidUtilities.dp(10));
            String letter = chat.title != null && chat.title.length() > 0 ? chat.title.substring(0, 1).toUpperCase(Locale.ROOT) : "S";
            TextView avatar = label(context, letter, 16, Color.WHITE);
            avatar.setGravity(Gravity.CENTER);
            avatar.setTypeface(Typeface.DEFAULT_BOLD);
            avatar.setBackground(rounded(0xff3390ec, 24));
            row.addView(avatar, new LinearLayout.LayoutParams(AndroidUtilities.dp(52), AndroidUtilities.dp(52)));

            LinearLayout mid = new LinearLayout(context);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(4), 0, 0);
            TextView title = label(context, chat.title == null ? ("Чат " + chat.id) : chat.title, 16, color(Theme.key_windowBackgroundWhiteBlackText, Color.BLACK));
            title.setTypeface(Typeface.DEFAULT_BOLD);
            TextView subtitle = label(context, chat.lastMessage == null || chat.lastMessage.isEmpty() ? "Нет сообщений" : chat.lastMessage, 14, color(Theme.key_windowBackgroundWhiteGrayText, 0xff888888));
            subtitle.setMaxLines(1);
            subtitle.setEllipsize(TextUtils.TruncateAt.END);
            mid.addView(title);
            mid.addView(subtitle);
            row.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));
            final SpherChat open = chat;
            row.setOnClickListener(v -> presentFragment(new SpherChatsActivity(sessionToken, open.id, open.title)));
            items.addView(row);
            View line = new View(context);
            line.setBackgroundColor(0x11000000);
            items.addView(line, new LinearLayout.LayoutParams(-1, 1));
        }
    }

    private void loadChats(Context context) {
        if (loading) return;
        loading = true;
        SpherApi.getChats(sessionToken, new SpherApi.ChatsCallback() {
            @Override public void onSuccess(List<SpherChat> chats) {
                loading = false;
                cachedChats.clear();
                if (chats != null) cachedChats.addAll(chats);
                renderChats(context, cachedChats);
            }
            @Override public void onError(String error) {
                loading = false;
                showEmpty("Ошибка загрузки\n" + error);
            }
        });
    }

    private void showNewChatDialog() {
        if (getParentActivity() == null) return;
        final EditText input = new EditText(getParentActivity());
        input.setHint("+222… или цифры номера Spher");
        input.setSingleLine(true);
        input.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(12), AndroidUtilities.dp(16), AndroidUtilities.dp(12));
        new android.app.AlertDialog.Builder(getParentActivity())
                .setTitle("Новый чат Spher")
                .setMessage("Введи номер Spher пользователя")
                .setView(input)
                .setPositiveButton("Начать", (d, w) -> {
                    String num = input.getText() == null ? "" : input.getText().toString().trim();
                    if (num.isEmpty()) return;
                    SpherApi.createDirectChat(sessionToken, num, new SpherApi.ActionCallback() {
                        @Override public void onSuccess(String id) {
                            presentFragment(new SpherChatsActivity(sessionToken, id, num));
                        }
                        @Override public void onError(String error) {
                            Toast.makeText(getParentActivity(), error, Toast.LENGTH_LONG).show();
                        }
                    });
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void buildConversation(Context context) {
        int secondary = color(Theme.key_windowBackgroundWhiteGrayText, 0xff888888);
        ScrollView scroll = new ScrollView(context);
        items = new LinearLayout(context);
        items.setOrientation(LinearLayout.VERTICAL);
        items.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(12), AndroidUtilities.dp(12), AndroidUtilities.dp(12));
        scroll.addView(items);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout composer = new LinearLayout(context);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(8), AndroidUtilities.dp(8), AndroidUtilities.dp(8));
        composer.setBackgroundColor(color(Theme.key_windowBackgroundGray, 0xfff2f2f2));
        messageInput = new EditText(context);
        messageInput.setHint("Сообщение");
        messageInput.setMinLines(1);
        messageInput.setMaxLines(4);
        messageInput.setBackground(rounded(Color.WHITE, 20));
        messageInput.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(10), AndroidUtilities.dp(14), AndroidUtilities.dp(10));
        composer.addView(messageInput, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView send = label(context, "➤", 18, Color.WHITE);
        send.setGravity(Gravity.CENTER);
        send.setBackground(rounded(0xff3390ec, 22));
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(AndroidUtilities.dp(44), AndroidUtilities.dp(44));
        sendLp.leftMargin = AndroidUtilities.dp(8);
        composer.addView(send, sendLp);
        content.addView(composer, new LinearLayout.LayoutParams(-1, -2));

        send.setOnClickListener(v -> {
            String text = messageInput.getText() == null ? "" : messageInput.getText().toString().trim();
            if (text.isEmpty()) return;
            SpherApi.sendMessage(sessionToken, chatId, text, new SpherApi.ActionCallback() {
                @Override public void onSuccess(String value) {
                    messageInput.setText("");
                    loadMessages(context);
                }
                @Override public void onError(String error) {
                    Toast.makeText(getParentActivity(), error, Toast.LENGTH_LONG).show();
                }
            });
        });
        loadMessages(context);
    }

    private void loadMessages(Context context) {
        SpherApi.getMessages(sessionToken, chatId, new SpherApi.MessagesCallback() {
            @Override public void onSuccess(List<SpherMessage> messages) {
                items.removeAllViews();
                if (messages == null || messages.isEmpty()) {
                    TextView empty = label(context, "Напишите первое сообщение", 14, color(Theme.key_windowBackgroundWhiteGrayText, 0xff888888));
                    empty.setGravity(Gravity.CENTER);
                    empty.setPadding(0, AndroidUtilities.dp(24), 0, 0);
                    items.addView(empty);
                    return;
                }
                for (SpherMessage m : messages) {
                    boolean mine = false;
                    LinearLayout bubble = new LinearLayout(context);
                    bubble.setOrientation(LinearLayout.VERTICAL);
                    bubble.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(8), AndroidUtilities.dp(12), AndroidUtilities.dp(8));
                    bubble.setBackground(rounded(0xffeffdde, 14));
                    TextView body = label(context, m.text == null ? "" : m.text, 15, Color.BLACK);
                    TextView meta = label(context, m.createdAt == null ? "" : m.createdAt, 11, 0xff888888);
                    bubble.addView(body);
                    bubble.addView(meta);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                    lp.topMargin = AndroidUtilities.dp(6);
                    lp.gravity = Gravity.LEFT;
                    items.addView(bubble, lp);
                }
            }
            @Override public void onError(String error) {
                Toast.makeText(getParentActivity(), error, Toast.LENGTH_LONG).show();
            }
        });
    }
}
