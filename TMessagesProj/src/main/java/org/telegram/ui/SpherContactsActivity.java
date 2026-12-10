package org.telegram.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.SpherApi;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

public class SpherContactsActivity extends BaseFragment {
    private final String token;
    private LinearLayout contactsList;
    private TextView statusView;

    public SpherContactsActivity(String sessionToken) {
        token = sessionToken;
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle("Контакты Spher");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) {
                if (id == -1) finishFragment();
            }
        });

        ScrollView scroll = new ScrollView(context);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(14), AndroidUtilities.dp(16), AndroidUtilities.dp(24));
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        scroll.addView(root);
        fragmentView = scroll;

        TextView addButton = new TextView(context);
        addButton.setText("＋  Добавить контакт");
        addButton.setTextSize(16);
        addButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        addButton.setGravity(Gravity.CENTER);
        addButton.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(14), AndroidUtilities.dp(12), AndroidUtilities.dp(14));
        addButton.setTextColor(0xff3390ec);
        addButton.setOnClickListener(v -> showAddContactDialog(context));
        root.addView(addButton, new LinearLayout.LayoutParams(-1, -2));

        statusView = new TextView(context);
        statusView.setText("Загружаем контакты…");
        statusView.setTextSize(14);
        statusView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        statusView.setGravity(Gravity.CENTER);
        statusView.setPadding(0, AndroidUtilities.dp(24), 0, AndroidUtilities.dp(12));
        root.addView(statusView, new LinearLayout.LayoutParams(-1, -2));

        contactsList = new LinearLayout(context);
        contactsList.setOrientation(LinearLayout.VERTICAL);
        root.addView(contactsList, new LinearLayout.LayoutParams(-1, -2));

        loadContacts();
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (contactsList != null) loadContacts();
    }

    private void loadContacts() {
        if (contactsList == null || statusView == null) return;
        statusView.setVisibility(View.VISIBLE);
        statusView.setText("Загружаем контакты…");
        contactsList.removeAllViews();
        SpherApi.getSpherContacts(token, new SpherApi.ContactsCallback() {
            @Override public void onSuccess(JSONArray contacts) {
                if (contactsList == null) return;
                contactsList.removeAllViews();
                if (contacts.length() == 0) {
                    statusView.setText("Пока нет контактов. Нажми «Добавить контакт».");
                    return;
                }
                statusView.setVisibility(View.GONE);
                for (int i = 0; i < contacts.length(); i++) {
                    JSONObject item = contacts.optJSONObject(i);
                    if (item == null) continue;
                    String number = item.optString("spher_number", "");
                    String name = item.optString("display_name", "Spher User");
                    String username = item.optString("username", "");
                    TextView row = new TextView(getParentActivity());
                    String subtitle = number;
                    if (!username.isEmpty() && !"null".equals(username)) subtitle += "  ·  @" + username.replaceFirst("^@", "");
                    row.setText(name + "\n" + subtitle);
                    row.setTextSize(15);
                    row.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
                    row.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(13), AndroidUtilities.dp(12), AndroidUtilities.dp(13));
                    row.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
                    row.setOnClickListener(v -> openChat(number, name));
                    contactsList.addView(row, new LinearLayout.LayoutParams(-1, -2));
                    View divider = new View(getParentActivity());
                    divider.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
                    contactsList.addView(divider, new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(1)));
                }
            }

            @Override public void onError(String error) {
                if (statusView != null) {
                    statusView.setVisibility(View.VISIBLE);
                    statusView.setText(error == null ? "Не удалось загрузить контакты" : error);
                }
            }
        });
    }

    private void showAddContactDialog(Context context) {
        EditText numberInput = new EditText(context);
        numberInput.setSingleLine(true);
        numberInput.setTextSize(16);
        numberInput.setHint("Номер Spher: +222…");
        numberInput.setInputType(android.text.InputType.TYPE_CLASS_PHONE);
        numberInput.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(12), AndroidUtilities.dp(20), AndroidUtilities.dp(12));

        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Добавить контакт");
        builder.setView(numberInput);
        builder.setPositiveButton("Добавить", (dialog, which) -> {
            String number = numberInput.getText() == null ? "" : numberInput.getText().toString().trim();
            if (number.isEmpty()) {
                Toast.makeText(context, "Введи номер Spher", Toast.LENGTH_SHORT).show();
                return;
            }
            SpherApi.addSpherContact(token, number, new SpherApi.ActionCallback() {
                @Override public void onSuccess(String saved) {
                    Toast.makeText(context, "Контакт добавлен", Toast.LENGTH_SHORT).show();
                    loadContacts();
                }
                @Override public void onError(String error) {
                    Toast.makeText(context, error == null ? "Не удалось добавить контакт" : error, Toast.LENGTH_LONG).show();
                }
            });
        });
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void openChat(String number, String name) {
        if (number == null || number.isEmpty()) return;
        SpherApi.createDirectChat(token, number, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String id) {
                presentFragment(new SpherChatsActivity(token, id, name), true);
            }
            @Override public void onError(String error) {
                Toast.makeText(getParentActivity(), error == null ? "Не удалось открыть чат" : error, Toast.LENGTH_LONG).show();
            }
        });
    }
}
