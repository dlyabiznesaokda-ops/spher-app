package org.telegram.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.SpherApi;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

import java.util.ArrayList;
import java.util.List;

public class SpherCreateChatActivity extends BaseFragment {
    private final String token;
    private EditText titleInput;
    private EditText membersInput;
    private TextView groupButton;
    private TextView channelButton;
    private boolean creating;
    private int generation;

    public SpherCreateChatActivity(String sessionToken) {
        token = sessionToken;
    }

    @Override
    public void onFragmentDestroy() {
        generation++;
        creating = false;
        super.onFragmentDestroy();
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(org.telegram.messenger.R.drawable.ic_ab_back);
        actionBar.setTitle("Создать группу или канал");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) {
                if (id == -1) finishFragment();
            }
        });

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(12), AndroidUtilities.dp(16), AndroidUtilities.dp(12));
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        fragmentView = root;

        titleInput = new EditText(context);
        titleInput.setSingleLine(true);
        titleInput.setTextSize(16);
        titleInput.setHint("Название");
        root.addView(titleInput, new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(52)));

        membersInput = new EditText(context);
        membersInput.setTextSize(15);
        membersInput.setMinLines(2);
        membersInput.setMaxLines(5);
        membersInput.setGravity(Gravity.TOP);
        membersInput.setHint("Номера участников через запятую (+222…, +222…)");
        LinearLayout.LayoutParams membersLp = new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(112));
        membersLp.topMargin = AndroidUtilities.dp(12);
        root.addView(membersInput, membersLp);

        TextView note = new TextView(context);
        note.setText("Ты автоматически станешь создателем. Пока доступны создание и добавление участников при создании.");
        note.setTextSize(13);
        note.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        note.setPadding(0, AndroidUtilities.dp(10), 0, AndroidUtilities.dp(18));
        root.addView(note);

        groupButton = makeButton(context, "Создать группу");
        channelButton = makeButton(context, "Создать канал");
        root.addView(groupButton, new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(48)));
        LinearLayout.LayoutParams channelLp = new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(48));
        channelLp.topMargin = AndroidUtilities.dp(10);
        root.addView(channelButton, channelLp);

        groupButton.setOnClickListener(v -> create(context, false));
        channelButton.setOnClickListener(v -> create(context, true));
        return fragmentView;
    }

    private TextView makeButton(Context context, String value) {
        TextView button = new TextView(context);
        button.setText(value);
        button.setTextColor(Color.WHITE);
        button.setTextSize(15);
        button.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xff3390ec);
        bg.setCornerRadius(AndroidUtilities.dp(12));
        button.setBackground(bg);
        return button;
    }

    private void create(Context context, boolean channel) {
        if (creating) return;
        String title = titleInput.getText() == null ? "" : titleInput.getText().toString().trim();
        if (title.isEmpty()) {
            Toast.makeText(context, "Введи название", Toast.LENGTH_SHORT).show();
            return;
        }
        String raw = membersInput.getText() == null ? "" : membersInput.getText().toString().trim();
        List<String> numbers = new ArrayList<>();
        if (!raw.isEmpty()) {
            for (String part : raw.split("[,;\\s]+")) {
                String number = part.trim();
                if (!number.isEmpty()) numbers.add(number);
            }
        }
        creating = true;
        final int request = ++generation;
        groupButton.setEnabled(false);
        channelButton.setEnabled(false);
        groupButton.setText("Создаём…");
        channelButton.setText("Создаём…");
        SpherApi.ActionCallback callback = new SpherApi.ActionCallback() {
            @Override public void onSuccess(String chatId) {
                if (request != generation) return;
                creating = false;
                presentFragment(new SpherChatsActivity(token, chatId, title), true);
            }
            @Override public void onError(String error) {
                if (request != generation) return;
                creating = false;
                groupButton.setEnabled(true);
                channelButton.setEnabled(true);
                groupButton.setText("Создать группу");
                channelButton.setText("Создать канал");
                Toast.makeText(context, error == null ? "Не удалось создать чат" : error, Toast.LENGTH_LONG).show();
            }
        };
        if (channel) SpherApi.createChannel(token, title, numbers, callback);
        else SpherApi.createGroup(token, title, numbers, callback);
    }
}
