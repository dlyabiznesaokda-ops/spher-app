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
import org.telegram.messenger.SpherChatMember;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

import java.util.ArrayList;
import java.util.List;

public class SpherChatMembersActivity extends BaseFragment {
    private final String token;
    private final String chatId;
    private String myUserId = "";
    private LinearLayout rows;
    private EditText numberInput;
    private TextView addButton;
    private String myRole = "member";
    private int generation;

    public SpherChatMembersActivity(String sessionToken, String id) {
        token = sessionToken;
        chatId = id;
    }

    @Override public void onFragmentDestroy() {
        generation++;
        super.onFragmentDestroy();
    }

    @Override public View createView(Context context) {
        actionBar.setBackButtonImage(org.telegram.messenger.R.drawable.ic_ab_back);
        actionBar.setTitle("Участники");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
        });

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(10), AndroidUtilities.dp(14), AndroidUtilities.dp(10));
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        fragmentView = root;

        LinearLayout addRow = new LinearLayout(context);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        numberInput = new EditText(context);
        numberInput.setSingleLine(true);
        numberInput.setTextSize(14);
        numberInput.setHint("Номер Spher (+222…)");
        addRow.addView(numberInput, new LinearLayout.LayoutParams(0, AndroidUtilities.dp(48), 1f));
        addButton = button(context, "Добавить");
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(-2, AndroidUtilities.dp(42));
        addLp.leftMargin = AndroidUtilities.dp(8);
        addRow.addView(addButton, addLp);
        root.addView(addRow);
        addButton.setOnClickListener(v -> addMember(context));

        TextView hint = new TextView(context);
        hint.setText("Создатель может назначать администраторов. Администраторы могут удалять обычных участников.");
        hint.setTextSize(12);
        hint.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        hint.setPadding(0, AndroidUtilities.dp(8), 0, AndroidUtilities.dp(8));
        root.addView(hint);

        ScrollView scroll = new ScrollView(context);
        rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        loadMembers(context);
        return fragmentView;
    }

    private TextView button(Context context, String title) {
        TextView view = new TextView(context);
        view.setText(title);
        view.setTextSize(13);
        view.setTextColor(Color.WHITE);
        view.setGravity(Gravity.CENTER);
        view.setPadding(AndroidUtilities.dp(12), 0, AndroidUtilities.dp(12), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xff3390ec);
        bg.setCornerRadius(AndroidUtilities.dp(10));
        view.setBackground(bg);
        return view;
    }

    private void loadMembers(Context context) {
        final int request = ++generation;
        SpherApi.getChatMembers(token, chatId, new SpherApi.ChatMembersCallback() {
            @Override public void onSuccess(List<SpherChatMember> members, String role, String currentUserId) {
                if (request != generation || rows == null) return;
                myRole = role;
                myUserId = currentUserId == null ? "" : currentUserId;
                boolean canManage = "owner".equals(myRole) || "admin".equals(myRole);
                addButton.setVisibility(canManage ? View.VISIBLE : View.GONE);
                numberInput.setVisibility(canManage ? View.VISIBLE : View.GONE);
                renderMembers(context, members);
            }
            @Override public void onError(String error) {
                if (request != generation) return;
                Toast.makeText(context, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void renderMembers(Context context, List<SpherChatMember> members) {
        rows.removeAllViews();
        for (SpherChatMember member : members) {
            LinearLayout card = new LinearLayout(context);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(AndroidUtilities.dp(10), AndroidUtilities.dp(10), AndroidUtilities.dp(10), AndroidUtilities.dp(10));
            TextView name = new TextView(context);
            name.setText(member.getDisplayName() + "  ·  " + member.getRoleLabel());
            name.setTextSize(15);
            name.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            card.addView(name);
            TextView number = new TextView(context);
            number.setText(member.spherNumber);
            number.setTextSize(12);
            number.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            card.addView(number);

            boolean isOwner = "owner".equals(member.role);
            boolean isSelf = member.userId.equals(myUserId);
            if ("owner".equals(myRole) && !isOwner) {
                TextView roleAction = button(context, "admin".equals(member.role) ? "Снять администратора" : "Назначить администратором");
                roleAction.setTextColor(Color.WHITE);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(38));
                lp.topMargin = AndroidUtilities.dp(7);
                card.addView(roleAction, lp);
                roleAction.setOnClickListener(v -> changeRole(context, member, "admin".equals(member.role) ? "member" : "admin"));
            }
            if (!isOwner && (("owner".equals(myRole) || "admin".equals(myRole)) || (isSelf && !"owner".equals(myRole)))) {
                TextView remove = button(context, isSelf ? "Покинуть чат" : "Удалить участника");
                remove.setBackgroundColor(0xffd9534f);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(38));
                lp.topMargin = AndroidUtilities.dp(6);
                card.addView(remove, lp);
                remove.setOnClickListener(v -> removeMember(context, member));
            }
            rows.addView(card);
            View divider = new View(context);
            divider.setBackgroundColor(Theme.getColor(Theme.key_divider));
            rows.addView(divider, new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(1)));
        }
    }

    private void addMember(Context context) {
        String number = numberInput.getText() == null ? "" : numberInput.getText().toString().trim();
        if (number.isEmpty()) {
            Toast.makeText(context, "Введи номер Spher", Toast.LENGTH_SHORT).show();
            return;
        }
        addButton.setEnabled(false);
        SpherApi.addChatMember(token, chatId, number, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String value) {
                if (addButton == null) return;
                addButton.setEnabled(true);
                numberInput.setText("");
                loadMembers(context);
            }
            @Override public void onError(String error) {
                if (addButton == null) return;
                addButton.setEnabled(true);
                Toast.makeText(context, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void changeRole(Context context, SpherChatMember member, String role) {
        SpherApi.setChatMemberRole(token, chatId, member.userId, role, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String value) { loadMembers(context); }
            @Override public void onError(String error) { Toast.makeText(context, error, Toast.LENGTH_LONG).show(); }
        });
    }

    private void removeMember(Context context, SpherChatMember member) {
        SpherApi.removeChatMember(token, chatId, member.userId, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String value) {
                if (member.userId.equals(myUserId)) finishFragment();
                else loadMembers(context);
            }
            @Override public void onError(String error) { Toast.makeText(context, error, Toast.LENGTH_LONG).show(); }
        });
    }
}
