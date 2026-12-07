// Spher gifts and NFT market screen.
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
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

public class SpherMarketActivity extends BaseFragment {
    private final String token;
    private LinearLayout giftsBox;
    private LinearLayout nftBox;
    private EditText recipientInput;
    private long selectedGiftId;

    public SpherMarketActivity(String sessionToken) {
        token = sessionToken;
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle("Маркет Spher");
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

        root.addView(section(context, "Обычные подарки"));
        TextView giftHint = text(context, "Выбери подарок, введи номер получателя и отправь его за Spher Stars.");
        root.addView(giftHint);
        giftsBox = new LinearLayout(context);
        giftsBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(giftsBox);
        recipientInput = field(context, "Номер получателя +222…");
        recipientInput.setInputType(InputType.TYPE_CLASS_PHONE);
        root.addView(recipientInput);
        root.addView(button(context, "Отправить выбранный подарок", v -> sendSelectedGift()));

        root.addView(section(context, "NFT-дропы"));
        root.addView(text(context, "Получай доступные NFT из ограниченных выпусков. Один аккаунт может получить каждый дроп один раз."));
        nftBox = new LinearLayout(context);
        nftBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(nftBox);

        loadGifts();
        loadNftDrops();
        return fragmentView;
    }

    private TextView section(Context context, String value) {
        TextView t = text(context, value);
        t.setTextSize(18);
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        t.setPadding(0, AndroidUtilities.dp(16), 0, AndroidUtilities.dp(7));
        return t;
    }

    private TextView text(Context context, String value) {
        TextView t = new TextView(context);
        t.setText(value);
        t.setTextSize(14);
        t.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        t.setPadding(0, AndroidUtilities.dp(5), 0, AndroidUtilities.dp(5));
        return t;
    }

    private EditText field(Context context, String hint) {
        EditText e = new EditText(context);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setTextSize(15);
        e.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        e.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(10), AndroidUtilities.dp(12), AndroidUtilities.dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Theme.getColor(Theme.key_windowBackgroundGray));
        bg.setCornerRadius(AndroidUtilities.dp(10));
        e.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = AndroidUtilities.dp(8);
        e.setLayoutParams(lp);
        return e;
    }

    private TextView button(Context context, String title, View.OnClickListener listener) {
        TextView b = new TextView(context);
        b.setText(title);
        b.setTextSize(14);
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setTextColor(Color.WHITE);
        b.setGravity(Gravity.CENTER);
        b.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(12), AndroidUtilities.dp(12), AndroidUtilities.dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xff3390ec);
        bg.setCornerRadius(AndroidUtilities.dp(10));
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = AndroidUtilities.dp(7);
        b.setLayoutParams(lp);
        b.setOnClickListener(listener);
        return b;
    }

    private void addCard(LinearLayout parent, String title, String detail, String buttonText, View.OnClickListener listener) {
        LinearLayout card = new LinearLayout(getParentActivity());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(9), AndroidUtilities.dp(12), AndroidUtilities.dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Theme.getColor(Theme.key_windowBackgroundGray));
        bg.setCornerRadius(AndroidUtilities.dp(12));
        card.setBackground(bg);
        TextView heading = text(getParentActivity(), title);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        card.addView(heading);
        card.addView(text(getParentActivity(), detail));
        card.addView(button(getParentActivity(), buttonText, listener));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = AndroidUtilities.dp(8);
        parent.addView(card, lp);
    }

    private void loadGifts() {
        giftsBox.removeAllViews();
        TextView loading = text(getParentActivity(), "Загрузка каталога подарков…");
        giftsBox.addView(loading);
        SpherApi.listGifts(token, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String value) {
                giftsBox.removeAllViews();
                if (value == null || value.trim().isEmpty()) {
                    giftsBox.addView(text(getParentActivity(), "Пока нет обычных подарков."));
                    return;
                }
                for (String line : value.split("\\n")) {
                    String[] parts = line.split("\\|", -1);
                    if (parts.length < 3) continue;
                    long id;
                    try { id = Long.parseLong(parts[0]); } catch (Exception e) { continue; }
                    final long giftId = id;
                    String title = parts[1];
                    String price = parts[2];
                    addCard(giftsBox, title, "ID #" + giftId + " · " + price + " Spher Stars",
                            selectedGiftId == giftId ? "Выбран" : "Выбрать", v -> {
                                selectedGiftId = giftId;
                                loadGifts();
                            });
                }
            }
            @Override public void onError(String error) {
                giftsBox.removeAllViews();
                giftsBox.addView(text(getParentActivity(), error == null ? "Не удалось загрузить подарки" : error));
            }
        });
    }

    private void sendSelectedGift() {
        String peer = recipientInput.getText() == null ? "" : recipientInput.getText().toString().trim();
        if (selectedGiftId < 1 || peer.isEmpty()) {
            Toast.makeText(getParentActivity(), "Выбери подарок и введи номер получателя", Toast.LENGTH_SHORT).show();
            return;
        }
        SpherApi.sendGift(token, peer, selectedGiftId, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String value) {
                Toast.makeText(getParentActivity(), "Подарок отправлен. Остаток: " + value + " Stars", Toast.LENGTH_LONG).show();
            }
            @Override public void onError(String error) {
                Toast.makeText(getParentActivity(), error == null ? "Не удалось отправить подарок" : error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void loadNftDrops() {
        nftBox.removeAllViews();
        nftBox.addView(text(getParentActivity(), "Загрузка NFT-дропов…"));
        SpherApi.listNftDrops(token, new SpherApi.ActionCallback() {
            @Override public void onSuccess(String value) {
                nftBox.removeAllViews();
                try {
                    JSONObject response = new JSONObject(value);
                    JSONArray items = response.optJSONArray("items");
                    if (items == null || items.length() == 0) {
                        nftBox.addView(text(getParentActivity(), "Сейчас нет доступных NFT-дропов."));
                        return;
                    }
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject item = items.getJSONObject(i);
                        final String dropId = item.optString("id", "");
                        String title = item.optString("title", item.optString("gift_name", "NFT"));
                        String detail = item.optString("description", "");
                        detail += (detail.isEmpty() ? "" : "\n") + "Осталось: " + item.optInt("remaining", 0);
                        addCard(nftBox, title, detail, "Получить NFT", v -> {
                            SpherApi.claimNftDrop(token, dropId, new SpherApi.ActionCallback() {
                                @Override public void onSuccess(String result) {
                                    Toast.makeText(getParentActivity(), "NFT получен: " + result, Toast.LENGTH_LONG).show();
                                    loadNftDrops();
                                }
                                @Override public void onError(String error) {
                                    Toast.makeText(getParentActivity(), error == null ? "Не удалось получить NFT" : error, Toast.LENGTH_LONG).show();
                                }
                            });
                        });
                    }
                } catch (Exception e) {
                    nftBox.addView(text(getParentActivity(), "Не удалось разобрать каталог NFT."));
                }
            }
            @Override public void onError(String error) {
                nftBox.removeAllViews();
                nftBox.addView(text(getParentActivity(), error == null ? "Не удалось загрузить NFT-дропы" : error));
            }
        });
    }
}
