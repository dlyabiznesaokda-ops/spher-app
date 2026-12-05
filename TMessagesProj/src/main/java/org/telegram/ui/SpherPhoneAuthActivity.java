package org.telegram.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.SpherApi;
import org.telegram.messenger.SpherAuthData;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

/** Spher-owned phone/SMS sign-in screen. */
public class SpherPhoneAuthActivity extends BaseFragment {
    private static final String PREFS = "spher_auth";
    private static final String KEY_TOKEN = "session_token";
    private static final String KEY_PHONE = "phone_number";

    private EditText phoneInput;
    private EditText codeInput;
    private TextView sendCodeButton;
    private TextView verifyButton;
    private TextView statusView;
    private boolean codeRequested;
    private boolean busy;
    private int authRequestGeneration;

    @Override
    public void onFragmentDestroy() {
        authRequestGeneration++;
        busy = false;
        super.onFragmentDestroy();
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(0);
        actionBar.setTitle("Вход в Spher");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) { }
        });

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(36), AndroidUtilities.dp(24), AndroidUtilities.dp(24));
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));

        TextView title = text(context, "Добро пожаловать в Spher", 23, Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView subtitle = text(context, "Введи номер телефона — мы отправим SMS-код для входа в твой аккаунт.", 15, Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        subtitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subtitleLp = new LinearLayout.LayoutParams(-1, -2);
        subtitleLp.topMargin = AndroidUtilities.dp(12);
        subtitleLp.bottomMargin = AndroidUtilities.dp(28);
        root.addView(subtitle, subtitleLp);

        phoneInput = new EditText(context);
        phoneInput.setSingleLine(true);
        phoneInput.setTextSize(17);
        phoneInput.setInputType(3);
        phoneInput.setHint("+77001234567");
        phoneInput.setText("+7");
        phoneInput.setPadding(AndroidUtilities.dp(14), 0, AndroidUtilities.dp(14), 0);
        phoneInput.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(10), Theme.getColor(Theme.key_windowBackgroundGray)));
        root.addView(phoneInput, new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(52)));

        sendCodeButton = button(context, "Отправить SMS-код");
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(48));
        sendLp.topMargin = AndroidUtilities.dp(14);
        root.addView(sendCodeButton, sendLp);

        codeInput = new EditText(context);
        codeInput.setSingleLine(true);
        codeInput.setTextSize(18);
        codeInput.setInputType(2);
        codeInput.setHint("Код из SMS");
        codeInput.setGravity(Gravity.CENTER);
        codeInput.setLetterSpacing(0.2f);
        codeInput.setVisibility(View.GONE);
        codeInput.setPadding(AndroidUtilities.dp(14), 0, AndroidUtilities.dp(14), 0);
        codeInput.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(10), Theme.getColor(Theme.key_windowBackgroundGray)));
        LinearLayout.LayoutParams codeLp = new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(52));
        codeLp.topMargin = AndroidUtilities.dp(18);
        root.addView(codeInput, codeLp);

        verifyButton = button(context, "Подтвердить и войти");
        verifyButton.setVisibility(View.GONE);
        LinearLayout.LayoutParams verifyLp = new LinearLayout.LayoutParams(-1, AndroidUtilities.dp(48));
        verifyLp.topMargin = AndroidUtilities.dp(12);
        root.addView(verifyButton, verifyLp);

        statusView = text(context, "", 13, Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        statusView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(-1, -2);
        statusLp.topMargin = AndroidUtilities.dp(18);
        root.addView(statusView, statusLp);

        sendCodeButton.setOnClickListener(v -> requestCode());
        verifyButton.setOnClickListener(v -> verifyCode());
        fragmentView = root;

        restoreSession(context);
        return fragmentView;
    }

    private TextView text(Context context, String value, int size, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private TextView button(Context context, String value) {
        TextView view = text(context, value, 16, 0xffffffff);
        view.setGravity(Gravity.CENTER);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(10), 0xff3390ec));
        view.setClickable(true);
        view.setFocusable(true);
        return view;
    }

    private String phone() {
        return phoneInput == null || phoneInput.getText() == null ? "" : phoneInput.getText().toString().trim().replace(" ", "").replace("-", "").replace("(", "").replace(")", "");
    }

    private void setBusy(boolean value, String message) {
        busy = value;
        if (sendCodeButton != null) sendCodeButton.setEnabled(!value);
        if (verifyButton != null) verifyButton.setEnabled(!value);
        if (statusView != null) statusView.setText(message == null ? "" : message);
    }

    private void requestCode() {
        if (busy) return;
        String number = phone();
        if (!number.matches("^\\+[1-9]\\d{7,14}$")) {
            statusView.setText("Введи номер в международном формате, например +77001234567.");
            return;
        }
        setBusy(true, "Отправляем SMS…");
        final int requestGeneration = ++authRequestGeneration;
        SpherApi.requestPhoneCode(number, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String value) {
                if (requestGeneration != authRequestGeneration || getParentActivity() == null) return;
                codeRequested = true;
                codeInput.setVisibility(View.VISIBLE);
                verifyButton.setVisibility(View.VISIBLE);
                phoneInput.setEnabled(false);
                setBusy(false, "Код отправлен. Проверь SMS.");
            }
            @Override public void onError(String error) {
                if (requestGeneration != authRequestGeneration || getParentActivity() == null) return;
                setBusy(false, error);
            }
        });
    }

    private void verifyCode() {
        if (busy) return;
        String number = phone();
        String code = codeInput == null || codeInput.getText() == null ? "" : codeInput.getText().toString().trim();
        if (!codeRequested || !code.matches("^\\d{4,10}$")) {
            statusView.setText("Введи код из SMS.");
            return;
        }
        setBusy(true, "Проверяем код…");
        final int requestGeneration = ++authRequestGeneration;
        SpherApi.verifyPhoneCode(number, code, new SpherApi.AuthCallback() {
            @Override public void onSuccess(SpherAuthData data) {
                if (requestGeneration != authRequestGeneration || getParentActivity() == null) return;
                if (data == null || data.sessionToken == null || data.sessionToken.isEmpty()) {
                    setBusy(false, "Сервер не вернул действительную сессию. Попробуй ещё раз.");
                    return;
                }
                saveSession(number, data.sessionToken);
                setBusy(false, "Вход выполнен.");
                presentFragment(new SpherChatsActivity(data.sessionToken), true);
            }
            @Override public void onError(String error) {
                if (requestGeneration != authRequestGeneration || getParentActivity() == null) return;
                setBusy(false, error);
            }
        });
    }

    private void restoreSession(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String token = prefs.getString(KEY_TOKEN, "");
        if (token == null || token.isEmpty()) return;
        setBusy(true, "Проверяем сохранённую сессию…");
        final int requestGeneration = ++authRequestGeneration;
        SpherApi.getAuthSession(token, new SpherApi.AuthCallback() {
            @Override public void onSuccess(SpherAuthData data) {
                if (requestGeneration != authRequestGeneration || getParentActivity() == null) return;
                presentFragment(new SpherChatsActivity(token), true);
            }
            @Override public void onError(String error) {
                if (requestGeneration != authRequestGeneration || getParentActivity() == null) return;
                prefs.edit().remove(KEY_TOKEN).remove(KEY_PHONE).apply();
                setBusy(false, "Сессия истекла. Войди по номеру телефона.");
            }
        });
    }

    private void saveSession(String phone, String token) {
        if (getParentActivity() == null) return;
        getParentActivity().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_PHONE, phone).putString(KEY_TOKEN, token).apply();
    }
}
