/*
 * Spher chat interface.
 * This project contains code derived from Telegram for Android and is distributed
 * under the applicable GNU GPL license. Spher-specific UI and API integration
 * are maintained separately from Telegram services.
 */
package org.telegram.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextWatcher;
import android.text.InputType;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.SpherApi;
import org.telegram.messenger.SpherChat;
import org.telegram.messenger.SpherMessage;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.MenuDrawable;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.FragmentFloatingButton;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Spher chat screens built from the same Telegram UI components as the original
 * client (ActionBar, RecyclerListView, avatars, theme colors, floating button).
 * All chat data continues to come from Spher's own API (SpherApi).
 */
public class SpherChatsActivity extends BaseFragment {
    private final String sessionToken;
    private final String chatId;
    private final String chatTitle;

    // conversation screen
    private LinearLayout content;
    private RecyclerListView messagesView;
    private LinearLayoutManager messagesLayoutManager;
    private MessagesAdapter messagesAdapter;
    private TextView conversationEmptyView;
    private EditText messageInput;
    private ImageView sendButton;
    private final ArrayList<Object> rows = new ArrayList<>();
    private String lastMessageKey = "";
    private boolean firstMessagesLoad = true;
    private boolean sending;
    private boolean paused;
    private ChatHeader chatHeader;
    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (paused || chatId == null) return;
            loadMessages(false);
            AndroidUtilities.runOnUIThread(this, 5000);
        }
    };

    // chat list screen
    private RecyclerListView listView;
    private ChatsAdapter adapter;
    private TextView emptyView;
    private final ArrayList<SpherChat> cachedChats = new ArrayList<>();
    private final ArrayList<SpherChat> visibleChats = new ArrayList<>();
    private final ArrayList<FolderData> chatFolders = new ArrayList<>();
    private LinearLayout folderChips;
    private String activeFolderId = "";
    private String searchQuery = "";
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
        if (chatId == null) {
            createChatListView(context);
        } else {
            createConversationView(context);
        }
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        paused = false;
        if (chatId == null) {
            if (adapter != null) loadChats();
        } else {
            AndroidUtilities.cancelRunOnUIThread(pollRunnable);
            AndroidUtilities.runOnUIThread(pollRunnable, 5000);
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        paused = true;
        AndroidUtilities.cancelRunOnUIThread(pollRunnable);
    }

    @Override
    public void onFragmentDestroy() {
        super.onFragmentDestroy();
        paused = true;
        AndroidUtilities.cancelRunOnUIThread(pollRunnable);
    }

    // ------------------------------------------------------------------ chat list

    private void createChatListView(Context context) {
        actionBar.setBackButtonDrawable(new MenuDrawable());
        actionBar.setTitle("Spher");
        actionBar.setAllowOverlayTitle(true);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                // Telegram opens its side menu here; Spher opens settings for now.
                if (id == -1) presentFragment(new SpherProfileActivity(sessionToken), true);
            }
        });

        ActionBarMenu menu = actionBar.createMenu();
        ActionBarMenuItem searchItem = menu.addItem(0, R.drawable.outline_header_search)
                .setIsSearchField(true)
                .setActionBarMenuItemSearchListener(new ActionBarMenuItem.ActionBarMenuItemSearchListener() {
                    @Override
                    public void onSearchCollapse() {
                        searchQuery = "";
                        applyFilter();
                    }

                    @Override
                    public void onTextChanged(EditText editText) {
                        searchQuery = editText.getText() == null ? "" : editText.getText().toString();
                        applyFilter();
                    }
                });
        searchItem.setSearchFieldHint("Поиск");

        FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        fragmentView = root;

        HorizontalScrollView folderScroll = new HorizontalScrollView(context);
        folderScroll.setHorizontalScrollBarEnabled(false);
        folderChips = new LinearLayout(context);
        folderChips.setOrientation(LinearLayout.HORIZONTAL);
        folderChips.setGravity(Gravity.CENTER_VERTICAL);
        folderScroll.addView(folderChips, new HorizontalScrollView.LayoutParams(-2, -1));
        root.addView(folderScroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 44, Gravity.TOP | Gravity.LEFT));

        listView = new RecyclerListView(context);
        listView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        listView.setSelectorDrawableColor(Theme.getColor(Theme.key_listSelector));
        adapter = new ChatsAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((view, position) -> {
            if (position < 0 || position >= visibleChats.size()) return;
            SpherChat chat = visibleChats.get(position);
            presentFragment(new SpherChatsActivity(sessionToken, chat.id, chat.getDisplayTitle()));
        });
        root.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT,
                Gravity.TOP | Gravity.LEFT, 0, 44, 0, 58));

        emptyView = new TextView(context);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setTextSize(15);
        emptyView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        emptyView.setPadding(AndroidUtilities.dp(32), 0, AndroidUtilities.dp(32), 0);
        emptyView.setText("Загружаем чаты…");
        root.addView(emptyView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT,
                Gravity.TOP | Gravity.LEFT, 0, 44, 0, 58));

        FragmentFloatingButton fab = new FragmentFloatingButton(context, null);
        fab.setImageResource(R.drawable.filled_fab_compose_32);
        fab.setContentDescription("Создать чат, группу или канал");
        fab.setOnClickListener(v -> showNewChatDialog(context));
        FrameLayout.LayoutParams fabParams = FragmentFloatingButton.createDefaultLayoutParamsBig();
        fabParams.bottomMargin += AndroidUtilities.dp(58);
        root.addView(fab, fabParams);

        LinearLayout bottomTabs = new LinearLayout(context);
        bottomTabs.setOrientation(LinearLayout.HORIZONTAL);
        bottomTabs.setGravity(Gravity.CENTER);
        bottomTabs.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        TextView chatsTab = new TextView(context);
        chatsTab.setText("Чаты");
        chatsTab.setTextSize(14);
        chatsTab.setTypeface(AndroidUtilities.bold());
        chatsTab.setGravity(Gravity.CENTER);
        chatsTab.setTextColor(0xff3390ec);
        bottomTabs.addView(chatsTab, new LinearLayout.LayoutParams(0, AndroidUtilities.dp(58), 1f));
        TextView contactsTab = new TextView(context);
        contactsTab.setText("Контакты");
        contactsTab.setTextSize(14);
        contactsTab.setGravity(Gravity.CENTER);
        contactsTab.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        contactsTab.setOnClickListener(v -> presentFragment(new SpherContactsActivity(sessionToken), true));
        bottomTabs.addView(contactsTab, new LinearLayout.LayoutParams(0, AndroidUtilities.dp(58), 1f));
        TextView marketTab = new TextView(context);
        marketTab.setText("Магазин");
        marketTab.setTextSize(14);
        marketTab.setGravity(Gravity.CENTER);
        marketTab.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        marketTab.setOnClickListener(v -> presentFragment(new SpherMarketActivity(sessionToken), true));
        bottomTabs.addView(marketTab, new LinearLayout.LayoutParams(0, AndroidUtilities.dp(58), 1f));
        TextView profileTab = new TextView(context);
        profileTab.setText("Профиль");
        profileTab.setTextSize(14);
        profileTab.setGravity(Gravity.CENTER);
        profileTab.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        profileTab.setOnClickListener(v -> presentFragment(new SpherProfileActivity(sessionToken), true));
        bottomTabs.addView(profileTab, new LinearLayout.LayoutParams(0, AndroidUtilities.dp(58), 1f));
        root.addView(bottomTabs, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 58, Gravity.BOTTOM));

        buildFolderBar(context);
        loadFolders();
        loadChats();
    }

    private void loadChats() {
        if (loading) return;
        loading = true;
        SpherApi.getChats(sessionToken, new SpherApi.ChatsCallback() {
            @Override
            public void onSuccess(List<SpherChat> chats) {
                loading = false;
                if (adapter == null) return;
                cachedChats.clear();
                cachedChats.addAll(chats);
                applyFilter();
            }

            @Override
            public void onError(String error) {
                loading = false;
                if (adapter == null) return;
                if (cachedChats.isEmpty()) {
                    emptyView.setText(error == null || error.isEmpty() ? "Не удалось загрузить чаты" : error);
                    emptyView.setVisibility(View.VISIBLE);
                }
            }
        });
    }

    private static class FolderData {
        String id;
        String title;
        ArrayList<String> chatIds = new ArrayList<>();
    }

    private void loadFolders() {
        SpherApi.getChatFolders(sessionToken, new SpherApi.FoldersCallback() {
            @Override public void onSuccess(JSONArray items) {
                chatFolders.clear();
                for (int i = 0; i < items.length(); i++) {
                    JSONObject item = items.optJSONObject(i);
                    if (item == null) continue;
                    FolderData folder = new FolderData();
                    folder.id = item.optString("id", "");
                    folder.title = item.optString("title", "Папка");
                    JSONArray ids = item.optJSONArray("chat_ids");
                    if (ids != null) {
                        for (int j = 0; j < ids.length(); j++) folder.chatIds.add(ids.optString(j, ""));
                    }
                    chatFolders.add(folder);
                }
                if (!activeFolderId.isEmpty() && findFolder(activeFolderId) == null) activeFolderId = "";
                buildFolderBar(folderChips == null ? getParentActivity() : folderChips.getContext());
                applyFilter();
            }

            @Override public void onError(String error) {
                if (folderChips != null) {
                    Toast.makeText(folderChips.getContext(), error == null ? "Не удалось загрузить папки" : error, Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private FolderData findFolder(String id) {
        for (FolderData folder : chatFolders) if (folder.id.equals(id)) return folder;
        return null;
    }

    private void buildFolderBar(Context context) {
        if (folderChips == null || context == null) return;
        folderChips.removeAllViews();
        addFolderChip(context, "Все", "", activeFolderId.isEmpty(), null);
        for (FolderData folder : chatFolders) {
            addFolderChip(context, folder.title, folder.id, folder.id.equals(activeFolderId), folder);
        }
        addFolderChip(context, "Папки +", "manage", false, null);
    }

    private void addFolderChip(Context context, String title, String id, boolean selected, FolderData folder) {
        TextView chip = new TextView(context);
        chip.setText(title);
        chip.setTextSize(13);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(AndroidUtilities.dp(13), AndroidUtilities.dp(7), AndroidUtilities.dp(13), AndroidUtilities.dp(7));
        chip.setTextColor(selected ? Color.WHITE : Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        GradientDrawable background = new GradientDrawable();
        background.setColor(selected ? 0xff3390ec : Theme.getColor(Theme.key_windowBackgroundGray));
        background.setCornerRadius(AndroidUtilities.dp(18));
        chip.setBackground(background);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.leftMargin = AndroidUtilities.dp(4);
        params.rightMargin = AndroidUtilities.dp(4);
        folderChips.addView(chip, params);
        chip.setOnClickListener(v -> {
            if ("manage".equals(id)) {
                showFolderMenu(context);
                return;
            }
            activeFolderId = id;
            buildFolderBar(context);
            applyFilter();
        });
        if (folder != null) {
            chip.setOnLongClickListener(v -> {
                showFolderOptions(context, folder);
                return true;
            });
        }
    }

    private void showFolderMenu(Context context) {
        CharSequence[] options = chatFolders.isEmpty()
                ? new CharSequence[]{"Создать папку"}
                : new CharSequence[]{"Создать папку", "Добавить чаты в папку"};
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Папки чатов");
        builder.setItems(options, (dialog, which) -> {
            if (which == 0) showCreateFolderDialog(context);
            else showChooseFolderForChats(context);
        });
        builder.setNegativeButton("Закрыть", null);
        showDialog(builder.create());
    }

    private void showCreateFolderDialog(Context context) {
        EditText input = new EditText(context);
        input.setSingleLine(true);
        input.setHint("Название папки");
        input.setTextSize(16);
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Новая папка");
        builder.setView(input);
        builder.setPositiveButton("Создать", (dialog, which) -> {
            String title = input.getText() == null ? "" : input.getText().toString().trim();
            if (title.isEmpty()) {
                Toast.makeText(context, "Введи название папки", Toast.LENGTH_SHORT).show();
                return;
            }
            SpherApi.createChatFolder(sessionToken, title, new SpherApi.ActionCallback() {
                @Override public void onSuccess(String id) {
                    Toast.makeText(context, "Папка создана", Toast.LENGTH_SHORT).show();
                    loadFolders();
                }
                @Override public void onError(String error) {
                    Toast.makeText(context, error == null ? "Не удалось создать папку" : error, Toast.LENGTH_LONG).show();
                }
            });
        });
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void showFolderOptions(Context context, FolderData folder) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(folder.title);
        builder.setItems(new CharSequence[]{"Переименовать", "Удалить"}, (dialog, which) -> {
            if (which == 0) showRenameFolderDialog(context, folder);
            else showDeleteFolderDialog(context, folder);
        });
        showDialog(builder.create());
    }

    private void showRenameFolderDialog(Context context, FolderData folder) {
        EditText input = new EditText(context);
        input.setSingleLine(true);
        input.setText(folder.title);
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Переименовать папку");
        builder.setView(input);
        builder.setPositiveButton("Сохранить", (dialog, which) -> {
            String title = input.getText() == null ? "" : input.getText().toString().trim();
            SpherApi.updateChatFolder(sessionToken, folder.id, title, null, new SpherApi.ActionCallback() {
                @Override public void onSuccess(String id) { loadFolders(); }
                @Override public void onError(String error) {
                    Toast.makeText(context, error == null ? "Не удалось переименовать папку" : error, Toast.LENGTH_LONG).show();
                }
            });
        });
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void showDeleteFolderDialog(Context context, FolderData folder) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Удалить папку?");
        builder.setMessage("Чаты останутся в общем списке.");
        builder.setPositiveButton("Удалить", (dialog, which) -> SpherApi.deleteChatFolder(sessionToken, folder.id, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String id) {
                if (activeFolderId.equals(id)) activeFolderId = "";
                loadFolders();
            }
            @Override public void onError(String error) {
                Toast.makeText(context, error == null ? "Не удалось удалить папку" : error, Toast.LENGTH_LONG).show();
            }
        }));
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void showChooseFolderForChats(Context context) {
        if (cachedChats.isEmpty()) {
            Toast.makeText(context, "Сначала создай чат или группу", Toast.LENGTH_SHORT).show();
            return;
        }
        CharSequence[] titles = new CharSequence[chatFolders.size()];
        for (int i = 0; i < chatFolders.size(); i++) titles[i] = chatFolders.get(i).title;
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Выбери папку");
        builder.setItems(titles, (dialog, which) -> showChatSelectionDialog(context, chatFolders.get(which)));
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void showChatSelectionDialog(Context context, FolderData folder) {
        ScrollView scroll = new ScrollView(context);
        LinearLayout choices = new LinearLayout(context);
        choices.setOrientation(LinearLayout.VERTICAL);
        choices.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(8), AndroidUtilities.dp(18), AndroidUtilities.dp(8));
        CheckBox[] checks = new CheckBox[cachedChats.size()];
        for (int i = 0; i < cachedChats.size(); i++) {
            SpherChat chat = cachedChats.get(i);
            CheckBox check = new CheckBox(context);
            check.setText(chat.getDisplayTitle());
            check.setTextSize(15);
            check.setChecked(folder.chatIds.contains(chat.id));
            checks[i] = check;
            choices.addView(check, new LinearLayout.LayoutParams(-1, -2));
        }
        scroll.addView(choices);
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Чаты в папке «" + folder.title + "»");
        builder.setView(scroll);
        builder.setPositiveButton("Сохранить", (dialog, which) -> {
            JSONArray ids = new JSONArray();
            for (int i = 0; i < cachedChats.size(); i++) if (checks[i].isChecked()) ids.put(cachedChats.get(i).id);
            SpherApi.updateChatFolder(sessionToken, folder.id, null, ids, new SpherApi.ActionCallback() {
                @Override public void onSuccess(String id) {
                    Toast.makeText(context, "Папка сохранена", Toast.LENGTH_SHORT).show();
                    loadFolders();
                }
                @Override public void onError(String error) {
                    Toast.makeText(context, error == null ? "Не удалось сохранить папку" : error, Toast.LENGTH_LONG).show();
                }
            });
        });
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void applyFilter() {
        if (adapter == null) return;
        String q = searchQuery == null ? "" : searchQuery.trim().toLowerCase(Locale.ROOT);
        visibleChats.clear();
        FolderData activeFolder = activeFolderId.isEmpty() ? null : findFolder(activeFolderId);
        for (SpherChat chat : cachedChats) {
            boolean inFolder = activeFolder == null || activeFolder.chatIds.contains(chat.id);
            boolean matchesQuery = q.isEmpty()
                    || chat.getDisplayTitle().toLowerCase(Locale.ROOT).contains(q)
                    || previewOf(chat).toLowerCase(Locale.ROOT).contains(q);
            if (inFolder && matchesQuery) visibleChats.add(chat);
        }
        adapter.notifyDataSetChanged();
        if (visibleChats.isEmpty()) {
            if (activeFolder != null) emptyView.setText("В папке «" + activeFolder.title + "» пока нет чатов.");
            else emptyView.setText(q.isEmpty() ? "Пока нет чатов.\nНажмите на кнопку внизу, чтобы начать диалог." : "Ничего не найдено");
            emptyView.setVisibility(View.VISIBLE);
        } else {
            emptyView.setVisibility(View.GONE);
        }
    }

    private static String previewOf(SpherChat chat) {
        if (chat.lastMessage == null || chat.lastMessage.isEmpty() || "null".equals(chat.lastMessage)) return "";
        return chat.lastMessage.replace('\n', ' ');
    }

    private void showNewChatDialog(Context context) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Создать");
        builder.setItems(new CharSequence[]{"Новый чат", "Новая группа", "Новый канал", "Вступить по ссылке"},
                (dialog, which) -> {
                    if (which == 0) showDirectChatDialog(context);
                    else if (which == 1) showCreateMultiChatDialog(context, "group");
                    else if (which == 2) showCreateMultiChatDialog(context, "channel");
                    else if (which == 3) showJoinChatDialog(context);
                });
        showDialog(builder.create());
    }

    private void showJoinChatDialog(Context context) {
        EditText inviteInput = new EditText(context);
        inviteInput.setSingleLine(true);
        inviteInput.setTextSize(16);
        inviteInput.setHint("Вставь ссылку-приглашение Spher");
        inviteInput.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        inviteInput.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(12), AndroidUtilities.dp(20), AndroidUtilities.dp(12));

        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Вступить в группу или канал");
        builder.setView(inviteInput);
        builder.setPositiveButton("Вступить", (dialog, which) -> {
            String link = inviteInput.getText() == null ? "" : inviteInput.getText().toString().trim();
            if (link.isEmpty()) {
                Toast.makeText(context, "Вставь ссылку-приглашение", Toast.LENGTH_SHORT).show();
                return;
            }
            SpherApi.joinChatByInvite(sessionToken, link, new SpherApi.ActionCallback() {
                @Override public void onSuccess(String id) {
                    presentFragment(new SpherChatsActivity(sessionToken, id, "Чат Spher"), true);
                }
                @Override public void onError(String error) {
                    Toast.makeText(context, error == null ? "Не удалось вступить" : error, Toast.LENGTH_LONG).show();
                }
            });
        });
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void showDirectChatDialog(Context context) {
        EditText number = new EditText(context);
        number.setSingleLine(true);
        number.setTextSize(16);
        number.setHint("Номер Spher: +222…");
        number.setInputType(InputType.TYPE_CLASS_PHONE);
        number.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        number.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        number.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(12), AndroidUtilities.dp(24), AndroidUtilities.dp(12));

        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Новый чат");
        builder.setView(number);
        builder.setPositiveButton("Начать", (dialog, which) -> {
            String peer = number.getText() == null ? "" : number.getText().toString().trim();
            if (peer.isEmpty()) {
                Toast.makeText(context, "Введите номер Spher", Toast.LENGTH_SHORT).show();
                return;
            }
            SpherApi.createDirectChat(sessionToken, peer, new SpherApi.ActionCallback() {
                @Override public void onSuccess(String id) { presentFragment(new SpherChatsActivity(sessionToken, id, peer)); }
                @Override public void onError(String error) { Toast.makeText(context, error == null ? "Ошибка" : error, Toast.LENGTH_LONG).show(); }
            });
        });
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void showCreateMultiChatDialog(Context context, String chatType) {
        LinearLayout fields = new LinearLayout(context);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(8), AndroidUtilities.dp(20), 0);

        EditText titleInput = new EditText(context);
        titleInput.setSingleLine(true);
        titleInput.setTextSize(16);
        titleInput.setHint(chatType.equals("channel") ? "Название канала" : "Название группы");
        titleInput.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        fields.addView(titleInput, new LinearLayout.LayoutParams(-1, -2));

        EditText membersInput = new EditText(context);
        membersInput.setSingleLine(false);
        membersInput.setMinLines(1);
        membersInput.setMaxLines(3);
        membersInput.setTextSize(15);
        membersInput.setHint("Номера участников через запятую (необязательно)");
        membersInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        membersInput.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        fields.addView(membersInput, new LinearLayout.LayoutParams(-1, -2));

        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(chatType.equals("channel") ? "Новый канал Spher" : "Новая группа Spher");
        builder.setView(fields);
        builder.setPositiveButton("Создать", (dialog, which) -> {
            String title = titleInput.getText() == null ? "" : titleInput.getText().toString().trim();
            if (title.isEmpty()) {
                Toast.makeText(context, "Укажи название", Toast.LENGTH_SHORT).show();
                return;
            }
            ArrayList<String> memberNumbers = new ArrayList<>();
            String raw = membersInput.getText() == null ? "" : membersInput.getText().toString();
            if (!raw.trim().isEmpty()) {
                for (String value : raw.split("[,;\\n]+")) {
                    String number = value.trim();
                    if (!number.isEmpty()) memberNumbers.add(number);
                }
            }
            String endpoint = chatType.equals("channel") ? "/api/chats/channel" : "/api/chats/group";
            SpherApi.createMultiUserChat(sessionToken, endpoint, title, memberNumbers, new SpherApi.ActionCallback() {
                @Override public void onSuccess(String id) {
                    presentFragment(new SpherChatsActivity(sessionToken, id, title));
                }
                @Override public void onError(String error) {
                    Toast.makeText(context, error == null ? "Не удалось создать" : error, Toast.LENGTH_LONG).show();
                }
            });
        });
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private class ChatsAdapter extends RecyclerListView.SelectionAdapter {
        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return true;
        }

        @Override
        public int getItemCount() {
            return visibleChats.size();
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            ChatCell cell = new ChatCell(parent.getContext());
            cell.setLayoutParams(new RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(cell);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            ((ChatCell) holder.itemView).setChat(visibleChats.get(position), position != visibleChats.size() - 1);
        }
    }

    /**
     * Row with the same geometry and colors as Telegram's DialogCell:
     * 72dp height, round avatar on the left, bold name, gray single-line preview,
     * time at the top right and a divider that starts under the text.
     */
    private static class ChatCell extends View {
        private final AvatarDrawable avatarDrawable = new AvatarDrawable();
        private final TextPaint namePaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        private final TextPaint messagePaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        private final TextPaint timePaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        private final Paint dividerPaint = new Paint();
        private String name = "";
        private String message = "";
        private String time = "";
        private boolean divider;

        ChatCell(Context context) {
            super(context);
            namePaint.setTypeface(AndroidUtilities.bold());
            namePaint.setTextSize(AndroidUtilities.dp(17));
            messagePaint.setTextSize(AndroidUtilities.dp(16));
            timePaint.setTextSize(AndroidUtilities.dp(13));
            dividerPaint.setStrokeWidth(1);
        }

        void setChat(SpherChat chat, boolean showDivider) {
            name = chat.getDisplayTitle();
            message = previewOf(chat);
            if (message.isEmpty()) message = "Нет сообщений";
            time = formatTime(parseTime(chat.lastMessageAt));
            divider = showDivider;
            long id;
            try { id = Long.parseLong(chat.id); } catch (Exception e) { id = Math.abs((long) String.valueOf(chat.id).hashCode()); }
            String first = name.isEmpty() ? "S" : name;
            avatarDrawable.setInfo(id, first, null);
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), AndroidUtilities.dp(72) + (divider ? 1 : 0));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getMeasuredWidth();
            namePaint.setColor(Theme.getColor(Theme.key_chats_name));
            messagePaint.setColor(Theme.getColor(Theme.key_chats_message));
            timePaint.setColor(Theme.getColor(Theme.key_chats_date));

            int avatarLeft = AndroidUtilities.dp(10);
            int avatarTop = AndroidUtilities.dp(9);
            int avatarSize = AndroidUtilities.dp(54);
            avatarDrawable.setBounds(avatarLeft, avatarTop, avatarLeft + avatarSize, avatarTop + avatarSize);
            avatarDrawable.draw(canvas);

            int textLeft = AndroidUtilities.dp(72);
            int rightPad = AndroidUtilities.dp(15);
            int timeWidth = (int) Math.ceil(timePaint.measureText(time));
            canvas.drawText(time, w - rightPad - timeWidth, AndroidUtilities.dp(29), timePaint);

            int nameWidth = Math.max(0, w - textLeft - rightPad - timeWidth - AndroidUtilities.dp(6));
            CharSequence n = TextUtils.ellipsize(name, namePaint, nameWidth, TextUtils.TruncateAt.END);
            canvas.drawText(n.toString(), textLeft, AndroidUtilities.dp(31), namePaint);

            int messageWidth = Math.max(0, w - textLeft - rightPad);
            CharSequence m = TextUtils.ellipsize(message, messagePaint, messageWidth, TextUtils.TruncateAt.END);
            canvas.drawText(m.toString(), textLeft, AndroidUtilities.dp(55), messagePaint);

            if (divider) {
                dividerPaint.setColor(Theme.getColor(Theme.key_divider));
                canvas.drawLine(textLeft, getMeasuredHeight() - 1, w, getMeasuredHeight() - 1, dividerPaint);
            }
        }
    }

    private static long parseTime(String value) {
        if (value == null || value.isEmpty() || "null".equals(value)) return 0;
        try {
            String v = value.trim().replace('T', ' ');
            int dot = v.indexOf('.');
            if (dot > 0) v = v.substring(0, dot);
            if (v.endsWith("Z")) v = v.substring(0, v.length() - 1);
            SimpleDateFormat parser = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
            parser.setTimeZone(TimeZone.getTimeZone("UTC"));
            Date d = parser.parse(v.trim());
            return d == null ? 0 : d.getTime();
        } catch (Exception e) {
            return 0;
        }
    }

    private static String formatTime(long millis) {
        if (millis <= 0) return "";
        Calendar now = Calendar.getInstance();
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(millis);
        long days = (stripTime(now) - stripTime(then)) / (24L * 60 * 60 * 1000);
        Date date = new Date(millis);
        if (days <= 0) return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(date);
        if (days < 7) return new SimpleDateFormat("EEE", Locale.getDefault()).format(date);
        if (now.get(Calendar.YEAR) == then.get(Calendar.YEAR)) return new SimpleDateFormat("d MMM", Locale.getDefault()).format(date);
        return new SimpleDateFormat("dd.MM.yy", Locale.getDefault()).format(date);
    }

    private static long stripTime(Calendar c) {
        Calendar x = (Calendar) c.clone();
        x.set(Calendar.HOUR_OF_DAY, 0);
        x.set(Calendar.MINUTE, 0);
        x.set(Calendar.SECOND, 0);
        x.set(Calendar.MILLISECOND, 0);
        return x.getTimeInMillis();
    }

    // ------------------------------------------------------------------ conversation

    private static int dp(float value) {
        return AndroidUtilities.dp(value);
    }

    private static long avatarIdOf(String id) {
        try { return Long.parseLong(id); } catch (Exception e) { return Math.abs((long) String.valueOf(id).hashCode()); }
    }

    private void createConversationView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(false);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) {
                if (id == -1) finishFragment();
            }
        });
        chatHeader = new ChatHeader(context, chatTitle, chatId);
        chatHeader.setOnClickListener(v -> showChatSettingsDialog(context));
        actionBar.addView(chatHeader, 0,
                LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.TOP | Gravity.LEFT, 56, 0, 8, 0));

        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        fragmentView = content;

        FrameLayout listFrame = new FrameLayout(context);
        Drawable wallpaper = null;
        try { wallpaper = Theme.getCachedWallpaper(); } catch (Throwable ignored) {}
        if (wallpaper != null) listFrame.setBackground(wallpaper);
        else listFrame.setBackgroundColor(Theme.getColor(Theme.key_chat_wallpaper));

        messagesView = new RecyclerListView(context);
        messagesLayoutManager = new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false);
        messagesLayoutManager.setStackFromEnd(true);
        messagesView.setLayoutManager(messagesLayoutManager);
        messagesView.setVerticalScrollBarEnabled(false);
        messagesView.setPadding(0, dp(4), 0, dp(4));
        messagesView.setClipToPadding(false);
        messagesAdapter = new MessagesAdapter();
        messagesView.setAdapter(messagesAdapter);
        listFrame.addView(messagesView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        conversationEmptyView = new TextView(context);
        conversationEmptyView.setGravity(Gravity.CENTER);
        conversationEmptyView.setTextSize(15);
        conversationEmptyView.setTextColor(Theme.getColor(Theme.key_chat_serviceText));
        conversationEmptyView.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(Theme.getColor(Theme.key_chat_serviceBackground));
        pill.setCornerRadius(dp(16));
        conversationEmptyView.setBackground(pill);
        conversationEmptyView.setText("Загружаем сообщения…");
        listFrame.addView(conversationEmptyView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER));
        content.addView(listFrame, new LinearLayout.LayoutParams(-1, 0, 1f));

        View shadow = new View(context);
        shadow.setBackgroundColor(Theme.getColor(Theme.key_divider));
        content.addView(shadow, new LinearLayout.LayoutParams(-1, 1));

        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setGravity(Gravity.BOTTOM);
        panel.setBackgroundColor(Theme.getColor(Theme.key_chat_messagePanelBackground));

        messageInput = new EditText(context);
        messageInput.setHint("Сообщение");
        messageInput.setTextSize(18);
        messageInput.setTextColor(Theme.getColor(Theme.key_chat_messagePanelText));
        messageInput.setHintTextColor(Theme.getColor(Theme.key_chat_messagePanelHint));
        messageInput.setBackground(null);
        messageInput.setGravity(Gravity.CENTER_VERTICAL);
        messageInput.setMaxLines(6);
        messageInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        messageInput.setPadding(dp(16), dp(12), dp(8), dp(12));
        panel.addView(messageInput, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        sendButton = new ImageView(context);
        sendButton.setScaleType(ImageView.ScaleType.CENTER);
        sendButton.setImageResource(R.drawable.send_plane_26);
        sendButton.setColorFilter(new PorterDuffColorFilter(Theme.getColor(Theme.key_chat_messagePanelSend), PorterDuff.Mode.MULTIPLY));
        sendButton.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector), 1, dp(20)));
        sendButton.setVisibility(View.INVISIBLE);
        sendButton.setOnClickListener(v -> sendCurrentMessage(context));
        panel.addView(sendButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        content.addView(panel, new LinearLayout.LayoutParams(-1, -2));

        messageInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                sendButton.setVisibility(s != null && s.toString().trim().length() > 0 ? View.VISIBLE : View.INVISIBLE);
            }
            @Override public void afterTextChanged(Editable e) {}
        });

        loadMessages(true);
    }

    private void showChatSettingsDialog(Context context) {
        SpherApi.getChatSettings(sessionToken, chatId, new SpherApi.ProfileCallback() {
            @Override public void onSuccess(org.json.JSONObject settings) {
                String chatType = settings.optString("chat_type", "direct");
                if ("direct".equals(chatType)) {
                    Toast.makeText(context, "Настройки доступны для групп и каналов", Toast.LENGTH_SHORT).show();
                    return;
                }
                LinearLayout fields = new LinearLayout(context);
                fields.setOrientation(LinearLayout.VERTICAL);
                fields.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(8), AndroidUtilities.dp(20), 0);

                EditText titleInput = new EditText(context);
                titleInput.setSingleLine(true);
                titleInput.setTextSize(16);
                titleInput.setHint("Название");
                titleInput.setText(settings.optString("title", ""));
                titleInput.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
                fields.addView(titleInput, new LinearLayout.LayoutParams(-1, -2));

                EditText descriptionInput = new EditText(context);
                descriptionInput.setTextSize(15);
                descriptionInput.setHint("Описание группы или канала");
                descriptionInput.setMinLines(2);
                descriptionInput.setMaxLines(4);
                descriptionInput.setText(settings.optString("description", ""));
                descriptionInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
                descriptionInput.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
                fields.addView(descriptionInput, new LinearLayout.LayoutParams(-1, -2));

                boolean canManage = settings.optBoolean("can_manage", false);
                if (canManage) {
                    TextView inviteButton = new TextView(context);
                    inviteButton.setText("Создать ссылку-приглашение");
                    inviteButton.setTextSize(15);
                    inviteButton.setTextColor(0xff3390ec);
                    inviteButton.setPadding(0, AndroidUtilities.dp(14), 0, AndroidUtilities.dp(10));
                    inviteButton.setOnClickListener(v -> SpherApi.createInviteLink(sessionToken, chatId, new SpherApi.ActionCallback() {
                        @Override public void onSuccess(String link) {
                            new AlertDialog.Builder(context)
                                    .setTitle("Ссылка приглашения")
                                    .setMessage(link)
                                    .setPositiveButton("Скопировать", (d, w) -> {
                                        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                                        if (clipboard != null) {
                                            clipboard.setPrimaryClip(ClipData.newPlainText("Spher invite", link));
                                            Toast.makeText(context, "Ссылка скопирована", Toast.LENGTH_SHORT).show();
                                        }
                                    })
                                    .setNegativeButton("Закрыть", null)
                                    .show();
                        }
                        @Override public void onError(String error) {
                            Toast.makeText(context, error == null ? "Не удалось создать ссылку" : error, Toast.LENGTH_LONG).show();
                        }
                    }));
                    fields.addView(inviteButton, new LinearLayout.LayoutParams(-1, -2));
                }
                AlertDialog.Builder builder = new AlertDialog.Builder(context);
                builder.setTitle("Настройки " + ("channel".equals(chatType) ? "канала" : "группы"));
                builder.setMessage("Участников: " + settings.optInt("member_count", 1));
                builder.setView(fields);
                if (canManage) {
                    builder.setPositiveButton("Сохранить", (dialog, which) -> {
                        String title = titleInput.getText() == null ? "" : titleInput.getText().toString().trim();
                        String description = descriptionInput.getText() == null ? "" : descriptionInput.getText().toString().trim();
                        SpherApi.updateChatSettings(sessionToken, chatId, title, description, new SpherApi.ProfileCallback() {
                            @Override public void onSuccess(org.json.JSONObject updated) {
                                chatHeader.setTitle(updated.optString("title", title));
                                Toast.makeText(context, "Настройки сохранены", Toast.LENGTH_SHORT).show();
                            }
                            @Override public void onError(String error) {
                                Toast.makeText(context, error == null ? "Не удалось сохранить" : error, Toast.LENGTH_LONG).show();
                            }
                        });
                    });
                } else {
                    titleInput.setEnabled(false);
                    descriptionInput.setEnabled(false);
                    builder.setPositiveButton("Закрыть", null);
                }
                builder.setNegativeButton(canManage ? "Отмена" : "Готово", null);
                showDialog(builder.create());
            }
            @Override public void onError(String error) {
                Toast.makeText(context, error == null ? "Не удалось загрузить настройки" : error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void loadMessages(boolean forceScroll) {
        SpherApi.getMessages(sessionToken, chatId, new SpherApi.MessagesCallback() {
            @Override
            public void onSuccess(List<SpherMessage> messages) {
                if (messagesAdapter == null) return;
                String key = messages.size() + ":" + (messages.isEmpty() ? "" : messages.get(messages.size() - 1).id);
                if (!forceScroll && key.equals(lastMessageKey)) return;
                boolean wasAtBottom = rows.isEmpty() || messagesLayoutManager.findLastVisibleItemPosition() >= rows.size() - 2;
                lastMessageKey = key;
                rebuildRows(messages);
                messagesAdapter.notifyDataSetChanged();
                if (rows.isEmpty()) {
                    conversationEmptyView.setText("Здесь пока нет сообщений.\nНапишите первым!");
                    conversationEmptyView.setVisibility(View.VISIBLE);
                } else {
                    conversationEmptyView.setVisibility(View.GONE);
                    if (firstMessagesLoad || forceScroll || wasAtBottom) messagesView.scrollToPosition(rows.size() - 1);
                }
                firstMessagesLoad = false;
            }

            @Override
            public void onError(String error) {
                if (messagesAdapter == null || !rows.isEmpty()) return;
                conversationEmptyView.setText(error == null || error.isEmpty() ? "Не удалось загрузить сообщения" : error);
                conversationEmptyView.setVisibility(View.VISIBLE);
            }
        });
    }

    private void rebuildRows(List<SpherMessage> messages) {
        rows.clear();
        long lastDay = -1;
        for (int i = 0; i < messages.size(); i++) {
            SpherMessage m = messages.get(i);
            long t = parseTime(m.createdAt);
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(t);
            long day = stripTime(c);
            if (day != lastDay) {
                rows.add(formatDate(t, c));
                lastDay = day;
            }
            boolean prevSame = false, nextSame = false;
            if (i > 0) {
                SpherMessage prev = messages.get(i - 1);
                prevSame = prev.mine == m.mine && String.valueOf(prev.senderId).equals(String.valueOf(m.senderId)) && sameDay(prev, day);
            }
            if (i < messages.size() - 1) {
                SpherMessage next = messages.get(i + 1);
                nextSame = next.mine == m.mine && String.valueOf(next.senderId).equals(String.valueOf(m.senderId)) && sameDay(next, day);
            }
            rows.add(new MessageRow(m, prevSame, nextSame, t > 0 ? new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(t)) : ""));
        }
    }

    private static boolean sameDay(SpherMessage m, long day) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(parseTime(m.createdAt));
        return stripTime(c) == day;
    }

    private static String formatDate(long millis, Calendar then) {
        if (millis <= 0) return "";
        Calendar now = Calendar.getInstance();
        String pattern = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) ? "d MMMM" : "d MMMM yyyy";
        return new SimpleDateFormat(pattern, Locale.getDefault()).format(new Date(millis));
    }

    private void sendCurrentMessage(Context context) {
        if (sending) return;
        String text = messageInput == null || messageInput.getText() == null ? "" : messageInput.getText().toString().trim();
        if (text.isEmpty()) return;
        sending = true;
        SpherApi.sendMessage(sessionToken, chatId, text, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String ignored) {
                sending = false;
                if (messageInput == null) return;
                messageInput.setText("");
                loadMessages(true);
            }
            @Override public void onError(String error) {
                sending = false;
                Toast.makeText(context, error == null ? "Не удалось отправить сообщение" : error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private static class MessageRow {
        final SpherMessage message;
        final boolean prevSame;
        final boolean nextSame;
        final String time;

        MessageRow(SpherMessage message, boolean prevSame, boolean nextSame, String time) {
            this.message = message;
            this.prevSame = prevSame;
            this.nextSame = nextSame;
            this.time = time;
        }
    }

    private class MessagesAdapter extends RecyclerListView.SelectionAdapter {
        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return false;
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position) instanceof MessageRow ? 0 : 1;
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            View view = viewType == 0 ? new MessageCell(parent.getContext()) : new DateCell(parent.getContext());
            view.setLayoutParams(new RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(view);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            Object row = rows.get(position);
            if (row instanceof MessageRow) ((MessageCell) holder.itemView).setRow((MessageRow) row);
            else ((DateCell) holder.itemView).setText((String) row);
        }
    }

    /** Chat header: round avatar + bold title, laid out like Telegram's chat action bar. */
    private static class ChatHeader extends FrameLayout {
        private final TextView titleView;

        ChatHeader(Context context, String title, String id) {
            super(context);
            final AvatarDrawable avatarDrawable = new AvatarDrawable();
            avatarDrawable.setInfo(avatarIdOf(id), title == null || title.isEmpty() ? "S" : title, null);
            View avatar = new View(context) {
                @Override
                protected void onDraw(Canvas canvas) {
                    avatarDrawable.setBounds(0, 0, getMeasuredWidth(), getMeasuredHeight());
                    avatarDrawable.draw(canvas);
                }
            };
            addView(avatar, LayoutHelper.createFrame(42, 42, Gravity.LEFT | Gravity.CENTER_VERTICAL, 0, 0, 0, 0));

            titleView = new TextView(context);
            titleView.setText(title);
            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setTextSize(17);
            titleView.setSingleLine(true);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            titleView.setTextColor(Theme.getColor(Theme.key_actionBarDefaultTitle));
            addView(titleView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT | Gravity.CENTER_VERTICAL, 52, 0, 8, 0));
        }

        void setTitle(String title) {
            titleView.setText(title);
        }
    }

    /** Date separator pill ("5 декабря"), same look as Telegram's service message. */
    private static class DateCell extends View {
        private final TextPaint textPaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private String text = "";

        DateCell(Context context) {
            super(context);
            textPaint.setTypeface(AndroidUtilities.bold());
            textPaint.setTextSize(dp(15));
        }

        void setText(String value) {
            text = value == null ? "" : value;
            requestLayout();
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dp(38));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            textPaint.setColor(Theme.getColor(Theme.key_chat_serviceText));
            pillPaint.setColor(Theme.getColor(Theme.key_chat_serviceBackground));
            float textWidth = textPaint.measureText(text);
            float w = textWidth + dp(24);
            float h = dp(26);
            float left = (getMeasuredWidth() - w) / 2f;
            float top = (getMeasuredHeight() - h) / 2f;
            rect.set(left, top, left + w, top + h);
            canvas.drawRoundRect(rect, h / 2f, h / 2f, pillPaint);
            canvas.drawText(text, left + dp(12), top + dp(18), textPaint);
        }
    }

    /**
     * Message bubble with Telegram geometry: 17dp corners, small corner on the sender side,
     * grouping of consecutive messages, text and time inside the bubble.
     */
    private static class MessageCell extends View {
        private final TextPaint textPaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        private final TextPaint timePaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();
        private StaticLayout layout;
        private String time = "";
        private String text = "";
        private boolean mine;
        private boolean prevSame;
        private boolean timeOnNewLine;
        private int bubbleWidth;
        private int bubbleHeight;
        private int topGap;

        MessageCell(Context context) {
            super(context);
        }

        void setRow(MessageRow row) {
            text = row.message.text == null ? "" : row.message.text;
            time = row.time;
            mine = row.message.mine;
            prevSame = row.prevSame;
            topGap = dp(row.prevSame ? 2 : 6);
            requestLayout();
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            textPaint.setTextSize(dp(16));
            timePaint.setTextSize(dp(12));
            int maxText = (int) (width * 0.78f) - dp(22);
            if (maxText < dp(40)) maxText = dp(40);
            layout = StaticLayout.Builder.obtain(text, 0, text.length(), textPaint, maxText)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false)
                    .build();
            int textW = 0;
            for (int i = 0; i < layout.getLineCount(); i++) {
                textW = Math.max(textW, (int) Math.ceil(layout.getLineWidth(i)));
            }
            int timeW = (int) Math.ceil(timePaint.measureText(time));
            int lastW = (int) Math.ceil(layout.getLineWidth(layout.getLineCount() - 1));
            int timeBlock = timeW + dp(8);
            int innerW, innerH;
            if (lastW + timeBlock <= maxText) {
                timeOnNewLine = false;
                innerW = Math.max(textW, lastW + timeBlock);
                innerH = layout.getHeight();
            } else {
                timeOnNewLine = true;
                innerW = Math.max(textW, timeW);
                innerH = layout.getHeight() + dp(13);
            }
            bubbleWidth = innerW + dp(22);
            bubbleHeight = innerH + dp(14);
            setMeasuredDimension(width, bubbleHeight + topGap + dp(2));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (layout == null) return;
            int left = mine ? getMeasuredWidth() - dp(8) - bubbleWidth : dp(8);
            int top = topGap;
            float big = dp(17);
            float small = dp(6);
            float tl = big, tr = big, br = big, bl = big;
            if (mine) {
                tr = prevSame ? small : big;
                br = small;
            } else {
                tl = prevSame ? small : big;
                bl = small;
            }
            bubblePaint.setColor(Theme.getColor(mine ? Theme.key_chat_outBubble : Theme.key_chat_inBubble));
            rect.set(left, top, left + bubbleWidth, top + bubbleHeight);
            path.reset();
            path.addRoundRect(rect, new float[]{tl, tl, tr, tr, br, br, bl, bl}, Path.Direction.CW);
            canvas.drawPath(path, bubblePaint);

            textPaint.setColor(Theme.getColor(mine ? Theme.key_chat_messageTextOut : Theme.key_chat_messageTextIn));
            timePaint.setColor(Theme.getColor(mine ? Theme.key_chat_outTimeText : Theme.key_chat_inTimeText));
            canvas.save();
            canvas.translate(left + dp(11), top + dp(7));
            layout.draw(canvas);
            canvas.restore();

            float timeW = timePaint.measureText(time);
            canvas.drawText(time, left + bubbleWidth - dp(11) - timeW, top + bubbleHeight - dp(8), timePaint);
        }
    }
}
