/*
 * Spher wallet: balance, history, transfers and gifts.
 * Derived from Telegram Android structure under GNU GPL; Spher API is independent.
 */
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

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.SpherApi;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

import java.util.List;

public class SpherWalletActivity extends BaseFragment {
    private final String sessionToken;
    private TextView balanceView;
    private LinearLayout historyBox;
    private EditText peerInput;
    private EditText amountInput;
    private EditText giftPeerInput;
    private EditText giftIdInput;
    private TextView giftsList;

    public SpherWalletActivity(String token) {
        sessionToken = token;
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle("Spher Stars");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) {
                if (id == -1) finishFragment();
            }
        });

        ScrollView scroll = new ScrollView(context);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(16), AndroidUtilities.dp(16), AndroidUtilities.dp(24));
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        scroll.addView(root);
        fragmentView = scroll;

        balanceView = new TextView(context);
        balanceView.setTextSize(28);
        balanceView.setTypeface(Typeface.DEFAULT_BOLD);
        balanceView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        balanceView.setText("… Stars");
        root.addView(balanceView);

        TextView sub = new TextView(context);
        sub.setText("Баланс хранится и проверяется на сервере Spher");
        sub.setTextSize(13);
        sub.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        sub.setPadding(0, AndroidUtilities.dp(6), 0, AndroidUtilities.dp(16));
        root.addView(sub);

        root.addView(section(context, "Перевод Stars"));
        peerInput = field(context, "Номер получателя +222…");
        amountInput = field(context, "Сумма");
        amountInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        root.addView(peerInput);
        root.addView(amountInput);
        root.addView(button(context, "Отправить Stars", v -> doTransfer()));

        root.addView(section(context, "Подарки"));
        giftsList = new TextView(context);
        giftsList.setTextSize(14);
        giftsList.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        giftsList.setText("Загрузка каталога…");
        root.addView(giftsList);
        giftPeerInput = field(context, "Кому (номер Spher)");
        giftIdInput = field(context, "ID подарка");
        giftIdInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        root.addView(giftPeerInput);
        root.addView(giftIdInput);
        root.addView(button(context, "Отправить подарок", v -> doSendGift()));

        root.addView(section(context, "История"));
        historyBox = new LinearLayout(context);
        historyBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(historyBox);

        refresh();
        return fragmentView;
    }

    private TextView section(Context context, String title) {
        TextView t = new TextView(context);
        t.setText(title);
        t.setTextSize(16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        t.setPadding(0, AndroidUtilities.dp(18), 0, AndroidUtilities.dp(8));
        return t;
    }

    private EditText field(Context context, String hint) {
        EditText e = new EditText(context);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setTextSize(15);
        e.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(12), AndroidUtilities.dp(12), AndroidUtilities.dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Theme.getColor(Theme.key_windowBackgroundGray));
        bg.setCornerRadius(AndroidUtilities.dp(10));
        e.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = AndroidUtilities.dp(8);
        e.setLayoutParams(lp);
        return e;
    }

    private TextView button(Context context, String text, View.OnClickListener click) {
        TextView b = new TextView(context);
        b.setText(text);
        b.setGravity(Gravity.CENTER);
        b.setTextColor(Color.WHITE);
        b.setTextSize(15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(14), AndroidUtilities.dp(12), AndroidUtilities.dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xff3390ec);
        bg.setCornerRadius(AndroidUtilities.dp(12));
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = AndroidUtilities.dp(10);
        b.setLayoutParams(lp);
        b.setOnClickListener(click);
        return b;
    }

    private void refresh() {
        SpherApi.getStarsBalance(sessionToken, new SpherApi.StarsBalanceCallback() {
            @Override public void onSuccess(long balance, String premiumUntil, String spherNumber) {
                balanceView.setText(balance + " Stars");
            }
            @Override public void onError(String error) {
                balanceView.setText("Ошибка баланса");
                Toast.makeText(getParentActivity(), error, Toast.LENGTH_SHORT).show();
            }
        });
        SpherApi.getStarsHistory(sessionToken, new SpherApi.StarsHistoryCallback() {
            @Override public void onSuccess(List<JSONObject> items) {
                historyBox.removeAllViews();
                if (items.isEmpty()) {
                    TextView empty = new TextView(getParentActivity());
                    empty.setText("Пока нет операций");
                    empty.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
                    historyBox.addView(empty);
                    return;
                }
                for (JSONObject item : items) {
                    TextView row = new TextView(getParentActivity());
                    long amount = item.optLong("amount", 0);
                    String kind = item.optString("kind", "");
                    String sign = amount >= 0 ? "+" : "";
                    row.setText(sign + amount + " · " + kind);
                    row.setTextSize(14);
                    row.setPadding(0, AndroidUtilities.dp(6), 0, AndroidUtilities.dp(6));
                    row.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
                    historyBox.addView(row);
                }
            }
            @Override public void onError(String error) {
                Toast.makeText(getParentActivity(), error, Toast.LENGTH_SHORT).show();
            }
        });
        SpherApi.listGifts(sessionToken, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String value) {
                if (value == null || value.isEmpty()) {
                    giftsList.setText("Каталог пуст. Админ может добавить NFT/подарки.");
                    return;
                }
                StringBuilder sb = new StringBuilder();
                for (String line : value.split("\n")) {
                    String[] p = line.split("\\|");
                    if (p.length >= 3) sb.append("#").append(p[0]).append(" ").append(p[1]).append(" — ").append(p[2]).append(" Stars\n");
                }
                giftsList.setText(sb.toString().trim());
            }
            @Override public void onError(String error) {
                giftsList.setText(error);
            }
        });
    }

    private void doTransfer() {
        String peer = peerInput.getText() == null ? "" : peerInput.getText().toString().trim();
        String amountStr = amountInput.getText() == null ? "" : amountInput.getText().toString().trim();
        long amount;
        try { amount = Long.parseLong(amountStr); } catch (Exception e) { amount = 0; }
        if (peer.isEmpty() || amount < 1) {
            Toast.makeText(getParentActivity(), "Укажи получателя и сумму", Toast.LENGTH_SHORT).show();
            return;
        }
        SpherApi.transferStars(sessionToken, peer, amount, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String value) {
                Toast.makeText(getParentActivity(), "Переведено. Баланс: " + value, Toast.LENGTH_SHORT).show();
                refresh();
            }
            @Override public void onError(String error) {
                Toast.makeText(getParentActivity(), error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void doSendGift() {
        String peer = giftPeerInput.getText() == null ? "" : giftPeerInput.getText().toString().trim();
        String idStr = giftIdInput.getText() == null ? "" : giftIdInput.getText().toString().trim();
        long giftId;
        try { giftId = Long.parseLong(idStr); } catch (Exception e) { giftId = 0; }
        if (peer.isEmpty() || giftId < 1) {
            Toast.makeText(getParentActivity(), "Укажи получателя и ID подарка", Toast.LENGTH_SHORT).show();
            return;
        }
        SpherApi.sendGift(sessionToken, peer, giftId, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String value) {
                Toast.makeText(getParentActivity(), "Подарок отправлен. Баланс: " + value, Toast.LENGTH_SHORT).show();
                refresh();
            }
            @Override public void onError(String error) {
                Toast.makeText(getParentActivity(), error, Toast.LENGTH_LONG).show();
            }
        });
    }
}
