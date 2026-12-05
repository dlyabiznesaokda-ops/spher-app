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
import org.telegram.messenger.SpherContact;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

import java.util.List;

public class SpherContactsActivity extends BaseFragment {
    private final String sessionToken;
    private LinearLayout contactsList;
    private EditText numberInput;
    private TextView addButton;
    private boolean loading;
    private boolean adding;
    private int requestGeneration;

    public SpherContactsActivity(String token) {
        sessionToken = token;
    }

    @Override
    public void onFragmentDestroy() {
        requestGeneration++;
        loading = false;
        adding = false;
        super.onFragmentDestroy();
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(org.telegram.messenger.R.drawable.ic_ab_back);
        actionBar.setTitle("Контакты Spher");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) {
                if (id == -1) finishFragment();
            }
        });

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        fragmentView = root;

        LinearLayout addRow = new LinearLayout(context);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        addRow.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(8), AndroidUtilities.dp(12), AndroidUtilities.dp(8));
        numberInput = new EditText(context);
        numberInput.setSingleLine(true);
        numberInput.setTextSize(15);
        numberInput.setHint("Номер Spher: +222…");
        addRow.addView(numberInput, new LinearLayout.LayoutParams(0, AndroidUtilities.dp(48), 1f));
        addButton = text(context, "Добавить", Color.WHITE, 14);
        addButton.setGravity(Gravity.CENTER);
        addButton.setPadding(AndroidUtilities.dp(14), 0, AndroidUtilities.dp(14), 0);
        addButton.setBackground(rounded(0xff3390ec));
        addRow.addView(addButton, new LinearLayout.LayoutParams(-2, AndroidUtilities.dp(42)));
        root.addView(addRow);

        ScrollView scroll = new ScrollView(context);
        contactsList = new LinearLayout(context);
        contactsList.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(contactsList);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        addButton.setOnClickListener(v -> addContact(context));
        loadContacts();
        return fragmentView;
    }

    private GradientDrawable rounded(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(AndroidUtilities.dp(20));
        return shape;
    }

    private TextView text(Context context, String value, int color, int size) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextColor(color);
        view.setTextSize(size);
        return view;
    }

    private void loadContacts() {
        if (loading) return;
        loading = true;
        final int generation = ++requestGeneration;
        contactsList.removeAllViews();
        addInfo("Загружаем контакты…");
        SpherApi.getContacts(sessionToken, new SpherApi.ContactsCallback() {
            @Override public void onSuccess(List<SpherContact> contacts) {
                if (generation != requestGeneration || contactsList == null) return;
                loading = false;
                contactsList.removeAllViews();
                if (contacts == null || contacts.isEmpty()) {
                    addInfo("Пока нет контактов. Добавь пользователя по номеру Spher.");
                    return;
                }
                for (SpherContact contact : contacts) addContactRow(contact);
            }

            @Override public void onError(String error) {
                if (generation != requestGeneration || contactsList == null) return;
                loading = false;
                contactsList.removeAllViews();
                TextView retry = text(getParentActivity(),
                        error == null ? "Не удалось загрузить контакты. Нажми, чтобы повторить." : error + "\nНажми, чтобы повторить.",
                        Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), 14);
                retry.setGravity(Gravity.CENTER);
                retry.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(30), AndroidUtilities.dp(24), AndroidUtilities.dp(30));
                retry.setOnClickListener(v -> loadContacts());
                contactsList.addView(retry, new LinearLayout.LayoutParams(-1, -2));
            }
        });
    }

    private void addContactRow(SpherContact contact) {
        Context context = getParentActivity();
        if (context == null) return;
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(12), AndroidUtilities.dp(12), AndroidUtilities.dp(12));
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(context, contact.getDisplayName(), Theme.getColor(Theme.key_windowBackgroundWhiteBlackText), 16));
        if (!contact.username.isEmpty()) labels.addView(text(context, contact.spherNumber, Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), 13));
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView remove = text(context, "Удалить", 0xffd9534f, 13);
        row.addView(remove);
        row.setOnClickListener(v -> SpherApi.createDirectChat(sessionToken, contact.spherNumber, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String chatId) {
                if (chatId != null && !chatId.isEmpty()) presentFragment(new SpherChatsActivity(sessionToken, chatId, contact.getDisplayName()), true);
                else Toast.makeText(context, "Не удалось открыть диалог", Toast.LENGTH_SHORT).show();
            }
            @Override public void onError(String error) {
                Toast.makeText(context, error == null ? "Не удалось открыть диалог" : error, Toast.LENGTH_LONG).show();
            }
        }));
        remove.setOnClickListener(v -> SpherApi.deleteContact(sessionToken, contact.userId, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String ignored) { loadContacts(); }
            @Override public void onError(String error) {
                Toast.makeText(context, error == null ? "Не удалось удалить контакт" : error, Toast.LENGTH_LONG).show();
            }
        }));
        contactsList.addView(row, new LinearLayout.LayoutParams(-1, -2));
        View divider = new View(context);
        divider.setBackgroundColor(Theme.getColor(Theme.key_divider));
        contactsList.addView(divider, new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(1)));
    }

    private void addContact(Context context) {
        if (adding) return;
        String number = numberInput.getText() == null ? "" : numberInput.getText().toString().trim();
        if (number.isEmpty()) {
            Toast.makeText(context, "Введи номер Spher", Toast.LENGTH_SHORT).show();
            return;
        }
        adding = true;
        addButton.setEnabled(false);
        addButton.setText("Добавляем…");
        SpherApi.addContact(sessionToken, number, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String value) {
                adding = false;
                if (addButton != null) {
                    addButton.setEnabled(true);
                    addButton.setText("Добавить");
                }
                if (numberInput != null) numberInput.setText("");
                loadContacts();
            }
            @Override public void onError(String error) {
                adding = false;
                if (addButton != null) {
                    addButton.setEnabled(true);
                    addButton.setText("Добавить");
                }
                Toast.makeText(context, error == null ? "Не удалось добавить контакт" : error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void addInfo(String value) {
        Context context = getParentActivity();
        if (context == null || contactsList == null) return;
        TextView info = text(context, value, Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), 14);
        info.setGravity(Gravity.CENTER);
        info.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(30), AndroidUtilities.dp(24), AndroidUtilities.dp(30));
        contactsList.addView(info, new LinearLayout.LayoutParams(-1, -2));
    }
}
