package org.telegram.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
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

public class SpherProfileActivity extends BaseFragment {
    private final String token;
    private TextView nameView;
    private TextView usernameView;
    private TextView numberView;
    private TextView balanceView;
    private EditText nameInput;
    private EditText bioInput;
    private EditText usernameInput;

    public SpherProfileActivity(String sessionToken) {
        token = sessionToken;
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle("Мой профиль");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) {
                if (id == -1) finishFragment();
            }
        });

        ScrollView scroll = new ScrollView(context);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(18), AndroidUtilities.dp(18), AndroidUtilities.dp(28));
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        scroll.addView(root);
        fragmentView = scroll;

        nameView = value(context, "Загрузка профиля…", 24, true);
        root.addView(nameView);
        usernameView = value(context, "@username", 15, false);
        root.addView(usernameView);
        numberView = value(context, "Номер Spher: …", 14, false);
        root.addView(numberView);
        balanceView = value(context, "Spher Stars: …", 16, true);
        root.addView(balanceView);

        root.addView(section(context, "Изменить профиль"));
        nameInput = field(context, "Имя и фамилия");
        bioInput = field(context, "О себе");
        bioInput.setSingleLine(false);
        bioInput.setMinLines(2);
        root.addView(nameInput);
        root.addView(bioInput);
        root.addView(button(context, "Сохранить профиль", v -> saveProfile()));

        root.addView(section(context, "Username"));
        usernameInput = field(context, "username без @");
        usernameInput.setInputType(InputType.TYPE_CLASS_TEXT);
        root.addView(usernameInput);
        root.addView(button(context, "Сохранить username", v -> saveUsername()));

        root.addView(section(context, "Безопасность"));
        root.addView(button(context, "Активные сеансы", v -> showActiveSessions()));

        root.addView(section(context, "Мои возможности"));
        root.addView(button(context, "Маркет подарков и NFT", v -> presentFragment(new SpherMarketActivity(token), true)));
        root.addView(button(context, "Кошелёк Spher Stars", v -> presentFragment(new SpherWalletActivity(token), true)));

        loadProfile();
        loadBalance();
        return fragmentView;
    }

    private TextView value(Context context, String text, int size, boolean bold) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setPadding(0, AndroidUtilities.dp(5), 0, AndroidUtilities.dp(5));
        return view;
    }

    private TextView section(Context context, String text) {
        TextView view = value(context, text, 17, true);
        view.setPadding(0, AndroidUtilities.dp(20), 0, AndroidUtilities.dp(6));
        return view;
    }

    private EditText field(Context context, String hint) {
        EditText edit = new EditText(context);
        edit.setHint(hint);
        edit.setTextSize(15);
        edit.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        edit.setSingleLine(true);
        edit.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(10), AndroidUtilities.dp(12), AndroidUtilities.dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Theme.getColor(Theme.key_windowBackgroundGray));
        bg.setCornerRadius(AndroidUtilities.dp(10));
        edit.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = AndroidUtilities.dp(7);
        edit.setLayoutParams(lp);
        return edit;
    }

    private TextView button(Context context, String text, View.OnClickListener listener) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(15);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setTextColor(Color.WHITE);
        view.setGravity(Gravity.CENTER);
        view.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(13), AndroidUtilities.dp(12), AndroidUtilities.dp(13));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xff3390ec);
        bg.setCornerRadius(AndroidUtilities.dp(11));
        view.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = AndroidUtilities.dp(9);
        view.setLayoutParams(lp);
        view.setOnClickListener(listener);
        return view;
    }

    private void loadProfile() {
        SpherApi.getMyProfile(token, new SpherApi.ProfileCallback() {
            @Override public void onSuccess(JSONObject profile) {
                String name = profile.optString("display_name", "Spher User");
                String username = profile.optString("username", "");
                String number = profile.optString("spher_number", "");
                if (name == null || name.trim().isEmpty() || "null".equalsIgnoreCase(name)) name = "Spher User";
                if (username == null || "null".equalsIgnoreCase(username)) username = "";
                if (number == null || "null".equalsIgnoreCase(number)) number = "";
                nameView.setText(name);
                usernameView.setText(username.isEmpty() ? "Username не задан" : "@" + username.replaceFirst("^@", ""));
                numberView.setText("Номер Spher: " + (number.isEmpty() ? "не найден" : number));
                nameInput.setText(name);
                bioInput.setText(profile.optString("bio", ""));
                usernameInput.setText(username == null ? "" : username);
            }
            @Override public void onError(String error) {
                nameView.setText("Профиль Spher");
                usernameView.setText(error == null ? "Не удалось загрузить профиль" : error);
            }
        });
    }

    private void loadBalance() {
        SpherApi.getStarsBalance(token, new SpherApi.StarsBalanceCallback() {
            @Override public void onSuccess(long balance, String premiumUntil, String spherNumber) {
                balanceView.setText("⭐ " + balance + " Spher Stars");
                if (numberView != null && spherNumber != null && !spherNumber.isEmpty()) {
                    numberView.setText("Номер Spher: " + spherNumber);
                }
            }
            @Override public void onError(String error) {
                balanceView.setText("Баланс Stars недоступен");
            }
        });
    }

    private void showActiveSessions() {
        SpherApi.getActiveSessions(token, new SpherApi.SessionsCallback() {
            @Override public void onSuccess(JSONArray sessions) {
                if (sessions == null || sessions.length() == 0) {
                    Toast.makeText(getParentActivity(), "Активных сеансов нет", Toast.LENGTH_SHORT).show();
                    return;
                }
                StringBuilder message = new StringBuilder();
                for (int i = 0; i < sessions.length(); i++) {
                    JSONObject item = sessions.optJSONObject(i);
                    if (item == null) continue;
                    if (message.length() > 0) message.append("\n\n");
                    message.append("Сеанс #").append(item.optString("id", "?"));
                    message.append(item.optBoolean("is_current", false)
                            ? "\nЭто текущее устройство"
                            : "\nДругое устройство");
                    String created = item.optString("created_at", "");
                    String expires = item.optString("expires_at", "");
                    if (!created.isEmpty() && !"null".equals(created)) message.append("\nСоздан: ").append(created);
                    if (!expires.isEmpty() && !"null".equals(expires)) message.append("\nИстекает: ").append(expires);
                }
                new AlertDialog.Builder(getParentActivity())
                        .setTitle("Активные сеансы Spher")
                        .setMessage(message.toString())
                        .setPositiveButton("Закрыть", null)
                        .show();
            }
            @Override public void onError(String error) {
                Toast.makeText(getParentActivity(), error == null ? "Не удалось загрузить сеансы" : error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void saveProfile() {
        String name = nameInput.getText() == null ? "" : nameInput.getText().toString().trim();
        String bio = bioInput.getText() == null ? "" : bioInput.getText().toString().trim();
        if (name.isEmpty()) {
            Toast.makeText(getParentActivity(), "Введи имя", Toast.LENGTH_SHORT).show();
            return;
        }
        SpherApi.updateMyProfile(token, name, bio, new SpherApi.ProfileCallback() {
            @Override public void onSuccess(JSONObject profile) {
                Toast.makeText(getParentActivity(), "Профиль сохранён", Toast.LENGTH_SHORT).show();
                loadProfile();
            }
            @Override public void onError(String error) {
                Toast.makeText(getParentActivity(), error == null ? "Не удалось сохранить профиль" : error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void saveUsername() {
        String username = usernameInput.getText() == null ? "" : usernameInput.getText().toString().trim().replaceFirst("^@", "");
        SpherApi.updateSpherUsername(token, username, new SpherApi.ProfileCallback() {
            @Override public void onSuccess(JSONObject profile) {
                Toast.makeText(getParentActivity(), "Username сохранён", Toast.LENGTH_SHORT).show();
                loadProfile();
            }
            @Override public void onError(String error) {
                Toast.makeText(getParentActivity(), error == null ? "Не удалось сохранить username" : error, Toast.LENGTH_LONG).show();
            }
        });
    }
}
