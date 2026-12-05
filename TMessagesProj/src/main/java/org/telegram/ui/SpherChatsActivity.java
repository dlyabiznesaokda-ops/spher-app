/*
 * Spher chat interface.
 * This project contains code derived from Telegram for Android and is distributed
 * under the applicable GNU GPL license. Spher-specific UI and API integration
 * are maintained separately from Telegram services.
 */
package org.telegram.ui;

import android.content.Context;
import android.content.Intent;
import android.app.DownloadManager;
import android.media.MediaRecorder;
import android.media.MediaPlayer;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.SpherApi;
import org.telegram.messenger.SpherDialogRepository;
import org.telegram.messenger.SpherMessage;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.Adapters.SpherDialogsAdapter;
import org.telegram.ui.Components.RecyclerListView;

import androidx.recyclerview.widget.LinearLayoutManager;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.Locale;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.TimeZone;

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
    private ScrollView messageScroll;
    private EditText messageInput;
    private TextView sendButton;
    private TextView attachButton;
    private boolean uploadingAttachment;
    private int attachmentRequestGeneration;
    private static final int REQUEST_SPHER_ATTACHMENT = 7301;
    private boolean sendingMessage;
    private int messagesLoadGeneration;
    private int sendRequestGeneration;
    private EditText searchInput;
    private RecyclerListView dialogsList;
    private SpherDialogsAdapter dialogsAdapter;
    private TextView listEmptyView;
    private LinearLayout newChatPanel;
    private boolean creatingNewChat;
    private boolean loading;
    private boolean chatsLoadFailed;
    private int dialogsLoadGeneration;
    private boolean hasResumedOnce;
    private String currentAccountId = "";
    private final Map<String, Bitmap> attachmentPreviewCache = new HashMap<>();
    private final Set<String> attachmentPreviewLoading = new HashSet<>();
    private static final int REQUEST_SPHER_RECORD_AUDIO = 7302;
    private MediaRecorder voiceRecorder;
    private File voiceRecordingFile;
    private boolean recordingVoice;
    private TextView voiceRecordButton;
    private MediaPlayer activeVoicePlayer;

    public SpherChatsActivity(String token) {
        this(token, null, "Чаты");
    }

    public SpherChatsActivity(String token, String id, String title) {
        sessionToken = token;
        chatId = id;
        chatTitle = title == null ? "Чат" : title;
    }

    @Override
    public void onFragmentDestroy() {
        // Invalidate callbacks before the fragment's views are released.
        messagesLoadGeneration++;
        sendRequestGeneration++;
        attachmentRequestGeneration++;
        uploadingAttachment = false;
        attachmentPreviewCache.clear();
        attachmentPreviewLoading.clear();
        stopVoiceRecorder(false);
        releaseVoicePlayer();
        dialogsLoadGeneration++;
        loading = false;
        sendingMessage = false;
        super.onFragmentDestroy();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (chatId == null) {
            if (hasResumedOnce) {
                // Invalidate any request started before returning to this screen.
                dialogsLoadGeneration++;
                loading = false;
                loadChats();
            } else {
                hasResumedOnce = true;
            }
        }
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
        dialogsList = new RecyclerListView(context);
        dialogsList.setLayoutManager(new LinearLayoutManager(context));
        dialogsAdapter = new SpherDialogsAdapter(context, getCurrentAccount(),
                (spherChatId, title) -> presentFragment(new SpherChatsActivity(sessionToken, spherChatId, title), true));
        dialogsList.setAdapter(dialogsAdapter);
        listArea.addView(dialogsList, new FrameLayout.LayoutParams(-1, -1));

        listEmptyView = label(context, "Загружаем чаты…", 14, secondary);
        listEmptyView.setGravity(Gravity.CENTER);
        listEmptyView.setClickable(false);
        listArea.addView(listEmptyView, new FrameLayout.LayoutParams(-1, -1));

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
        bottom.addView(navItem(context, "Контакты", false, () -> presentFragment(new SpherContactsActivity(sessionToken), true)), new LinearLayout.LayoutParams(0, AndroidUtilities.dp(52), 1f));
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
        if (newChatPanel != null && newChatPanel.getParent() == content) {
            return;
        }
        LinearLayout panel = new LinearLayout(context);
        newChatPanel = panel;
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
        TextView createGroup = label(context, "Создать группу или канал", 13, 0xff3390ec);
        createGroup.setGravity(Gravity.CENTER);
        createGroup.setPadding(0, AndroidUtilities.dp(8), 0, AndroidUtilities.dp(8));
        createGroup.setOnClickListener(v -> presentFragment(new SpherCreateChatActivity(sessionToken), true));
        content.addView(createGroup, 1);
        go.setOnClickListener(v -> {
            if (creatingNewChat) return;
            String peer = number.getText() == null ? "" : number.getText().toString().trim();
            if (peer.isEmpty()) {
                Toast.makeText(context, "Введи номер Spher", Toast.LENGTH_SHORT).show();
                return;
            }
            creatingNewChat = true;
            go.setEnabled(false);
            go.setText("Создаём…");
            SpherApi.createDirectChat(sessionToken, peer, new SpherApi.ActionCallback() {
                @Override public void onSuccess(String id) {
                    if (id == null || id.trim().isEmpty()) {
                        creatingNewChat = false;
                        go.setEnabled(true);
                        go.setText("Начать");
                        Toast.makeText(context, "Сервер вернул пустой ID чата", Toast.LENGTH_LONG).show();
                        return;
                    }
                    presentFragment(new SpherChatsActivity(sessionToken, id, peer), true);
                }
                @Override public void onError(String error) {
                    creatingNewChat = false;
                    go.setEnabled(true);
                    go.setText("Начать");
                    Toast.makeText(context, error == null ? "Не удалось создать чат" : error, Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void loadChats() {
        if (loading || dialogsAdapter == null) return;
        loading = true;
        chatsLoadFailed = false;
        final int requestGeneration = ++dialogsLoadGeneration;
        if (listEmptyView != null) {
            listEmptyView.setText("Загружаем чаты…");
            listEmptyView.setOnClickListener(null);
            listEmptyView.setClickable(false);
            listEmptyView.setVisibility(View.VISIBLE);
        }
        SpherDialogRepository.load(sessionToken, new SpherDialogRepository.Callback() {
            @Override public void onSuccess(List<SpherDialogRepository.DialogItem> dialogs) {
                if (requestGeneration != dialogsLoadGeneration) return;
                loading = false;
                chatsLoadFailed = false;
                if (dialogsAdapter == null) return;
                dialogsAdapter.setItems(dialogs);
                updateDialogsEmptyState();
            }
            @Override public void onError(String error) {
                if (requestGeneration != dialogsLoadGeneration) return;
                loading = false;
                chatsLoadFailed = true;
                if (listEmptyView != null) {
                    listEmptyView.setText("Не удалось загрузить чаты. Нажми, чтобы повторить.");
                    listEmptyView.setClickable(true);
                    listEmptyView.setOnClickListener(view -> loadChats());
                    listEmptyView.setVisibility(View.VISIBLE);
                }
            }
        });
    }

    private void renderChats(String query) {
        if (dialogsAdapter == null) return;
        dialogsAdapter.setFilter(query);
        updateDialogsEmptyState();
    }

    private void updateDialogsEmptyState() {
        if (listEmptyView == null || dialogsAdapter == null) return;
        if (dialogsAdapter.getItemCount() == 0) {
            String query = searchInput == null || searchInput.getText() == null
                    ? "" : searchInput.getText().toString().trim();
            listEmptyView.setText(query.isEmpty()
                    ? "Пока нет чатов. Нажми +, чтобы начать диалог."
                    : "Ничего не найдено.");
            listEmptyView.setVisibility(View.VISIBLE);
        } else {
            listEmptyView.setVisibility(View.GONE);
        }
    }

    private void buildConversation(Context context) {
        TextView membersButton = label(context, "Участники и управление", 13, 0xff3390ec);
        membersButton.setGravity(Gravity.CENTER);
        membersButton.setPadding(0, AndroidUtilities.dp(9), 0, AndroidUtilities.dp(9));
        membersButton.setOnClickListener(v -> presentFragment(new SpherChatMembersActivity(sessionToken, chatId), true));
        content.addView(membersButton, new LinearLayout.LayoutParams(-1, -2));

        messageScroll = new ScrollView(context);
        messageScroll.setFillViewport(true);
        items = new LinearLayout(context);
        items.setOrientation(LinearLayout.VERTICAL);
        items.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(10), AndroidUtilities.dp(12), AndroidUtilities.dp(10));
        messageScroll.addView(items);
        content.addView(messageScroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout composer = new LinearLayout(context);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(6), AndroidUtilities.dp(8), AndroidUtilities.dp(6));
        messageInput = new EditText(context);
        messageInput.setHint("Сообщение");
        messageInput.setTextSize(15);
        messageInput.setMinLines(1);
        messageInput.setMaxLines(4);
        messageInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        messageInput.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(8), AndroidUtilities.dp(14), AndroidUtilities.dp(8));
        messageInput.setBackground(rounded(color(Theme.key_windowBackgroundGray, 0xffeeeeee), 22));
        TextView attach = label(context, "+", 25, color(Theme.key_windowBackgroundWhiteBlackText, Color.BLACK));
        attach.setGravity(Gravity.CENTER);
        attach.setBackground(rounded(color(Theme.key_windowBackgroundGray, 0xffeeeeee), 24));
        attachButton = attach;
        TextView voice = label(context, "●", 19, 0xffe05252);
        voice.setGravity(Gravity.CENTER);
        voice.setBackground(rounded(color(Theme.key_windowBackgroundGray, 0xffeeeeee), 24));
        voiceRecordButton = voice;
        LinearLayout.LayoutParams voiceLp = new LinearLayout.LayoutParams(AndroidUtilities.dp(42), AndroidUtilities.dp(42));
        voiceLp.rightMargin = AndroidUtilities.dp(6);
        composer.addView(voice, voiceLp);
        voice.setOnClickListener(v -> toggleVoiceRecording(context));
        LinearLayout.LayoutParams attachLp = new LinearLayout.LayoutParams(AndroidUtilities.dp(42), AndroidUtilities.dp(42));
        attachLp.rightMargin = AndroidUtilities.dp(7);
        composer.addView(attach, attachLp);
        composer.addView(messageInput, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView send = label(context, "➤", 22, Color.WHITE);
        send.setGravity(Gravity.CENTER);
        send.setBackground(rounded(0xff3390ec, 24));
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(AndroidUtilities.dp(46), AndroidUtilities.dp(46));
        sendLp.leftMargin = AndroidUtilities.dp(8);
        composer.addView(send, sendLp);
        content.addView(composer);
        attach.setOnClickListener(v -> chooseSpherAttachment());
        send.setOnClickListener(v -> sendCurrentMessage(context));
        messageInput.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendCurrentMessage(context);
                return true;
            }
            return false;
        });
        SpherApi.getAuthSession(sessionToken, new SpherApi.AuthCallback() {
            @Override public void onSuccess(org.telegram.messenger.SpherAuthData data) {
                currentAccountId = data == null || data.accountId == null ? "" : data.accountId;
                loadMessages();
            }
            @Override public void onError(String error) {
                // Keep the conversation readable even if profile lookup is temporarily unavailable.
                loadMessages();
            }
        });
    }

    private String formatMessageTime(String value) {
        long timestamp = org.telegram.messenger.SpherDialogRepository.parseTimestampMillis(value);
        if (timestamp <= 0) return "";
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(timestamp));
    }

    private void loadMessages() {
        final int requestGeneration = ++messagesLoadGeneration;
        SpherApi.getMessages(sessionToken, chatId, new SpherApi.MessagesCallback() {
            @Override public void onSuccess(List<SpherMessage> messages) {
                if (requestGeneration != messagesLoadGeneration) return;
                Context activity = getParentActivity();
                if (items == null || activity == null) return;
                List<org.telegram.messenger.SpherMessagePresentation> presentation =
                        org.telegram.messenger.SpherMessagePresentation.from(messages, currentAccountId);
                Map<String, SpherMessage> messagesById = new HashMap<>();
                for (SpherMessage source : messages) messagesById.put(source.id, source);
                items.removeAllViews();
                if (presentation.isEmpty()) addInfo("Начни переписку — отправь первое сообщение.");
                for (org.telegram.messenger.SpherMessagePresentation message : presentation) {
                    boolean outgoing = message.outgoing;
                    LinearLayout bubbleContent = new LinearLayout(activity);
                    bubbleContent.setOrientation(LinearLayout.VERTICAL);
                    bubbleContent.setPadding(AndroidUtilities.dp(13), AndroidUtilities.dp(8),
                            AndroidUtilities.dp(11), AndroidUtilities.dp(6));

                    SpherMessage sourceMessage = messagesById.get(message.id);
                    boolean hasAttachment = sourceMessage != null && sourceMessage.hasAttachment();
                    String displayText = hasAttachment
                            ? (sourceMessage.attachmentFileName.isEmpty() ? message.text : sourceMessage.attachmentFileName)
                            : message.text;
                    TextView body = label(activity, displayText, 16,
                            color(Theme.key_windowBackgroundWhiteBlackText, Color.BLACK));
                    body.setMaxWidth(AndroidUtilities.dp(280));
                    if (hasAttachment) {
                        body.setCompoundDrawablePadding(AndroidUtilities.dp(6));
                        body.setText(displayText + "  ·  " + Math.max(1, sourceMessage.attachmentFileSize / 1024) + " КБ");
                        body.setTextColor(0xff3390ec);
                        if ("photo".equals(sourceMessage.messageType)) {
                            body.setText(displayText + "  ·  Нажми, чтобы показать");
                            ImageView preview = new ImageView(activity);
                            preview.setAdjustViewBounds(true);
                            preview.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                            preview.setMaxWidth(AndroidUtilities.dp(260));
                            preview.setMaxHeight(AndroidUtilities.dp(260));
                            LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(
                                    AndroidUtilities.dp(240), AndroidUtilities.dp(180));
                            previewLp.topMargin = AndroidUtilities.dp(6);
                            Bitmap cached = attachmentPreviewCache.get(sourceMessage.attachmentId);
                            if (cached != null) {
                                preview.setImageBitmap(cached);
                                preview.setVisibility(View.VISIBLE);
                            } else {
                                preview.setVisibility(View.GONE);
                            }
                            preview.setOnClickListener(v -> downloadSpherAttachment(activity, sourceMessage));
                            body.setOnClickListener(v -> loadSpherImagePreview(activity, sourceMessage, preview, body));
                            bubbleContent.addView(body, new LinearLayout.LayoutParams(-2, -2));
                            bubbleContent.addView(preview, previewLp);
                        } else if ("voice".equals(sourceMessage.messageType)) {
                            body.setText("▶  Голосовое сообщение  ·  " + Math.max(1, sourceMessage.attachmentFileSize / 1024) + " КБ");
                            body.setOnClickListener(v -> playSpherVoiceMessage(activity, sourceMessage, body));
                        } else {
                            body.setOnClickListener(v -> downloadSpherAttachment(activity, sourceMessage));
                        }
                    }
                    if (!hasAttachment || (!"photo".equals(sourceMessage.messageType))) {
                        bubbleContent.addView(body, new LinearLayout.LayoutParams(-2, -2));
                    }

                    String time = message.timestampMillis > 0
                            ? new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(message.timestampMillis))
                            : "";
                    if (!time.isEmpty()) {
                        TextView timeView = label(activity, time, 11,
                                color(Theme.key_windowBackgroundWhiteGrayText, 0xff777777));
                        timeView.setGravity(Gravity.RIGHT);
                        LinearLayout.LayoutParams timeLp = new LinearLayout.LayoutParams(-1, -2);
                        timeLp.topMargin = AndroidUtilities.dp(2);
                        bubbleContent.addView(timeView, timeLp);
                    }

                    int bubbleColor = outgoing
                            ? color(Theme.key_chat_outBubble, 0xffd9fdd3)
                            : color(Theme.key_chat_inBubble, color(Theme.key_windowBackgroundGray, 0xffeeeeee));
                    bubbleContent.setBackground(rounded(bubbleColor, 17));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                    lp.gravity = outgoing ? Gravity.RIGHT : Gravity.LEFT;
                    lp.bottomMargin = AndroidUtilities.dp(7);
                    items.addView(bubbleContent, lp);
                }
                if (messageScroll != null) {
                    messageScroll.post(() -> {
                        if (requestGeneration == messagesLoadGeneration && messageScroll != null) {
                            messageScroll.fullScroll(View.FOCUS_DOWN);
                        }
                    });
                }
                if (!presentation.isEmpty()) {
                    String lastReadId = presentation.get(presentation.size() - 1).id;
                    SpherApi.markChatRead(sessionToken, chatId, lastReadId, new SpherApi.ActionCallback() {
                        @Override public void onSuccess(String ignored) {
                            if (requestGeneration != messagesLoadGeneration) return;
                        }
                        @Override public void onError(String error) {
                            if (requestGeneration != messagesLoadGeneration) return;
                            android.util.Log.w("SpherChatsActivity", "Read receipt failed: " + error);
                        }
                    });
                }
            }
            @Override public void onError(String error) {
                if (requestGeneration != messagesLoadGeneration) return;
                if (items != null && getParentActivity() != null) {
                    items.removeAllViews();
                    addInfo(error == null ? "Не удалось загрузить сообщения" : error);
                }
            }
        });
    }

    private void toggleVoiceRecording(Context context) {
        if (recordingVoice) {
            stopVoiceRecorder(true);
            return;
        }
        if (android.os.Build.VERSION.SDK_INT >= 23
                && context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, REQUEST_SPHER_RECORD_AUDIO);
            return;
        }
        startVoiceRecorder(context);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_SPHER_RECORD_AUDIO) {
            Context context = getParentActivity();
            if (context == null) return;
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startVoiceRecorder(context);
            } else {
                Toast.makeText(context, "Разреши доступ к микрофону для записи голосовых", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void startVoiceRecorder(Context context) {
        try {
            voiceRecordingFile = File.createTempFile("spher-voice-", ".m4a", context.getCacheDir());
            voiceRecorder = new MediaRecorder();
            voiceRecorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            voiceRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            voiceRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            voiceRecorder.setAudioEncodingBitRate(64000);
            voiceRecorder.setAudioSamplingRate(44100);
            voiceRecorder.setOutputFile(voiceRecordingFile.getAbsolutePath());
            voiceRecorder.prepare();
            voiceRecorder.start();
            recordingVoice = true;
            if (voiceRecordButton != null) {
                voiceRecordButton.setText("■");
                voiceRecordButton.setTextColor(Color.WHITE);
                voiceRecordButton.setBackground(rounded(0xffe05252, 24));
            }
            Toast.makeText(context, "Идёт запись. Нажми ■, чтобы отправить.", Toast.LENGTH_SHORT).show();
        } catch (Exception error) {
            stopVoiceRecorder(false);
            Toast.makeText(context, "Не удалось начать запись: " + error.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void stopVoiceRecorder(boolean upload) {
        File recorded = voiceRecordingFile;
        boolean wasRecording = recordingVoice;
        recordingVoice = false;
        if (voiceRecorder != null) {
            try { if (wasRecording) voiceRecorder.stop(); } catch (Exception ignored) {}
            try { voiceRecorder.reset(); } catch (Exception ignored) {}
            try { voiceRecorder.release(); } catch (Exception ignored) {}
            voiceRecorder = null;
        }
        if (voiceRecordButton != null) {
            voiceRecordButton.setText("●");
            voiceRecordButton.setTextColor(0xffe05252);
            voiceRecordButton.setBackground(rounded(color(Theme.key_windowBackgroundGray, 0xffeeeeee), 24));
        }
        voiceRecordingFile = null;
        if (!upload || !wasRecording || recorded == null || !recorded.exists()) {
            if (recorded != null) recorded.delete();
            return;
        }
        try {
            long length = recorded.length();
            if (length < 1000 || length > 4L * 1024 * 1024) {
                recorded.delete();
                Context context = getParentActivity();
                if (context != null) Toast.makeText(context, "Запись пустая или превышает 4 МБ", Toast.LENGTH_LONG).show();
                return;
            }
            byte[] data = new byte[(int) length];
            try (FileInputStream input = new FileInputStream(recorded)) {
                int offset = 0;
                while (offset < data.length) {
                    int count = input.read(data, offset, data.length - offset);
                    if (count < 0) break;
                    offset += count;
                }
                if (offset != data.length) throw new Exception("Не удалось прочитать запись");
            }
            Context context = getParentActivity();
            if (context != null) uploadSpherAttachment(context, "voice-" + System.currentTimeMillis() + ".m4a", "audio/mp4", data);
        } catch (Exception error) {
            Context context = getParentActivity();
            if (context != null) Toast.makeText(context, "Не удалось отправить запись", Toast.LENGTH_LONG).show();
        } finally {
            recorded.delete();
        }
    }

    private void playSpherVoiceMessage(Context context, SpherMessage message, TextView button) {
        button.setEnabled(false);
        button.setText("Загружаем аудио…");
        SpherApi.downloadAttachment(sessionToken, chatId, message.attachmentId,
                new SpherApi.AttachmentDownloadCallback() {
            @Override public void onSuccess(byte[] data, String mimeType, String fileName) {
                try {
                    File audio = File.createTempFile("spher-play-", ".m4a", context.getCacheDir());
                    try (java.io.FileOutputStream output = new java.io.FileOutputStream(audio)) {
                        output.write(data);
                    }
                    releaseVoicePlayer();
                    activeVoicePlayer = new MediaPlayer();
                    activeVoicePlayer.setDataSource(audio.getAbsolutePath());
                    activeVoicePlayer.setOnCompletionListener(player -> {
                        player.release();
                        if (activeVoicePlayer == player) activeVoicePlayer = null;
                        audio.delete();
                        if (button.getParent() != null) {
                            button.setEnabled(true);
                            button.setText("▶  Голосовое сообщение");
                        }
                    });
                    activeVoicePlayer.setOnErrorListener((player, what, extra) -> {
                        player.release();
                        if (activeVoicePlayer == player) activeVoicePlayer = null;
                        audio.delete();
                        if (button.getParent() != null) {
                            button.setEnabled(true);
                            button.setText("Не удалось воспроизвести · повторить");
                        }
                        return true;
                    });
                    activeVoicePlayer.prepareAsync();
                    activeVoicePlayer.setOnPreparedListener(player -> {
                        player.start();
                        if (button.getParent() != null) button.setText("♫  Воспроизводится…");
                    });
                } catch (Exception error) {
                    button.setEnabled(true);
                    button.setText("Не удалось открыть аудио · повторить");
                }
            }
            @Override public void onError(String error) {
                button.setEnabled(true);
                button.setText("Не удалось загрузить · повторить");
            }
        });
    }

    private void releaseVoicePlayer() {
        if (activeVoicePlayer != null) {
            try { activeVoicePlayer.stop(); } catch (Exception ignored) {}
            try { activeVoicePlayer.release(); } catch (Exception ignored) {}
            activeVoicePlayer = null;
        }
    }

    private void chooseSpherAttachment() {
        if (uploadingAttachment || getParentActivity() == null) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/jpeg", "image/png", "image/webp", "application/pdf"});
        startActivityForResult(intent, REQUEST_SPHER_ATTACHMENT);
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_SPHER_ATTACHMENT || resultCode != android.app.Activity.RESULT_OK || data == null || data.getData() == null) return;
        Context context = getParentActivity();
        if (context == null || uploadingAttachment) return;
        Uri uri = data.getData();
        try {
            String mime = context.getContentResolver().getType(uri);
            if (mime == null) mime = "";
            String fileName = "attachment";
            try (Cursor cursor = context.getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (nameIndex >= 0) fileName = cursor.getString(nameIndex);
                }
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (InputStream input = context.getContentResolver().openInputStream(uri)) {
                if (input == null) throw new Exception("Не удалось открыть файл");
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (output.size() + count > 4 * 1024 * 1024) throw new Exception("Максимальный размер файла — 4 МБ");
                    output.write(buffer, 0, count);
                }
            }
            uploadSpherAttachment(context, fileName, mime, output.toByteArray());
        } catch (Exception error) {
            Toast.makeText(context, error.getMessage() == null ? "Не удалось прочитать файл" : error.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void uploadSpherAttachment(Context context, String fileName, String mime, byte[] bytes) {
        uploadingAttachment = true;
        final int request = ++attachmentRequestGeneration;
        if (attachButton != null) {
            attachButton.setEnabled(false);
            attachButton.setText("…");
        }
        SpherApi.uploadAttachment(sessionToken, chatId, fileName, mime, bytes, new SpherApi.AttachmentCallback() {
            @Override public void onSuccess(String messageId, String attachmentId, String uploadedName, String mimeType) {
                if (request != attachmentRequestGeneration) return;
                uploadingAttachment = false;
                if (attachButton != null) {
                    attachButton.setEnabled(true);
                    attachButton.setText("+");
                }
                loadMessages();
            }
            @Override public void onError(String error) {
                if (request != attachmentRequestGeneration) return;
                uploadingAttachment = false;
                if (attachButton != null) {
                    attachButton.setEnabled(true);
                    attachButton.setText("+");
                }
                Toast.makeText(context, error == null ? "Не удалось отправить файл" : error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void loadSpherImagePreview(Context context, SpherMessage message, ImageView target, TextView caption) {
        if (message.attachmentId == null || message.attachmentId.isEmpty()) return;
        Bitmap cached = attachmentPreviewCache.get(message.attachmentId);
        if (cached != null) {
            target.setImageBitmap(cached);
            target.setVisibility(View.VISIBLE);
            caption.setText(message.attachmentFileName + "  ·  Фото");
            return;
        }
        if (!attachmentPreviewLoading.add(message.attachmentId)) return;
        caption.setText("Загружаем фото…");
        SpherApi.downloadAttachment(sessionToken, chatId, message.attachmentId,
                new SpherApi.AttachmentDownloadCallback() {
            @Override public void onSuccess(byte[] data, String mimeType, String fileName) {
                new Thread(() -> {
                    Bitmap bitmap = null;
                    try {
                        BitmapFactory.Options bounds = new BitmapFactory.Options();
                        bounds.inJustDecodeBounds = true;
                        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
                        BitmapFactory.Options options = new BitmapFactory.Options();
                        options.inSampleSize = 1;
                        while (bounds.outWidth / options.inSampleSize > 520
                                || bounds.outHeight / options.inSampleSize > 520) {
                            options.inSampleSize *= 2;
                        }
                        bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, options);
                    } catch (Exception ignored) { }
                    final Bitmap decoded = bitmap;
                    AndroidUtilities.runOnUIThread(() -> {
                        attachmentPreviewLoading.remove(message.attachmentId);
                        if (items == null || getParentActivity() == null || target.getParent() == null) return;
                        if (decoded == null) {
                            caption.setText("Не удалось показать фото · нажми для загрузки");
                            return;
                        }
                        attachmentPreviewCache.put(message.attachmentId, decoded);
                        target.setImageBitmap(decoded);
                        target.setVisibility(View.VISIBLE);
                        caption.setText(message.attachmentFileName + "  ·  Фото");
                    });
                }).start();
            }
            @Override public void onError(String error) {
                attachmentPreviewLoading.remove(message.attachmentId);
                if (items != null && target.getParent() != null) {
                    caption.setText("Не удалось загрузить фото · нажми ещё раз");
                }
            }
        });
    }

    private void downloadSpherAttachment(Context context, SpherMessage message) {
        try {
            DownloadManager manager = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
            if (manager == null) throw new Exception("Загрузка файлов недоступна");
            Uri uri = Uri.parse(SpherApi.getAttachmentUrl(chatId, message.attachmentId));
            DownloadManager.Request request = new DownloadManager.Request(uri);
            request.addRequestHeader("Authorization", "Bearer " + sessionToken);
            request.setTitle(message.attachmentFileName.isEmpty() ? "Файл Spher" : message.attachmentFileName);
            request.setDescription("Загрузка из чата Spher");
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                    message.attachmentFileName.isEmpty() ? "spher-file" : message.attachmentFileName);
            manager.enqueue(request);
            Toast.makeText(context, "Файл загружается в папку Downloads", Toast.LENGTH_SHORT).show();
        } catch (Exception error) {
            Toast.makeText(context, error.getMessage() == null ? "Не удалось начать загрузку" : error.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void sendCurrentMessage(Context context) {
        if (sendingMessage || messageInput == null) return;
        String text = messageInput.getText() == null ? "" : messageInput.getText().toString().trim();
        if (text.isEmpty()) return;
        sendingMessage = true;
        final int requestGeneration = ++sendRequestGeneration;
        messageInput.setEnabled(false);
        if (sendButton != null) sendButton.setEnabled(false);
        SpherApi.sendMessage(sessionToken, chatId, text, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String ignored) {
                if (requestGeneration != sendRequestGeneration) return;
                sendingMessage = false;
                if (messageInput != null) {
                    messageInput.setText("");
                    messageInput.setEnabled(true);
                }
                if (sendButton != null) sendButton.setEnabled(true);
                loadMessages();
            }
            @Override public void onError(String error) {
                if (requestGeneration != sendRequestGeneration) return;
                sendingMessage = false;
                if (messageInput != null) messageInput.setEnabled(true);
                if (sendButton != null) sendButton.setEnabled(true);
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
