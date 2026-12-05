package org.telegram.ui;

import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;

import org.telegram.messenger.SpherDialogRepository;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.Cells.DialogCell;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Adapters.SpherDialogsAdapter;

/**
 * Spher-owned dialogs screen hosted by DialogsActivity so existing Telegram
 * DialogCell visuals can be reused without creating Telegram dialog IDs.
 */
public final class SpherNativeDialogsActivity extends DialogsActivity {

    private static final String PREFS = "spher_auth";
    private static final String KEY_TOKEN = "session_token";

    private String sessionToken;
    private RecyclerListView listView;
    private SpherDialogsAdapter adapter;
    private TextView emptyView;

    public SpherNativeDialogsActivity() {
        super(new Bundle());
    }

    @Override
    public View createView(Context context) {
        sessionToken = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_TOKEN, "");

        actionBar.setBackButtonImage(0);
        actionBar.setTitle("Spher");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                // The root Spher dialogs screen has no back action.
            }
        });

        FrameLayout root = new FrameLayout(context);
        listView = new RecyclerListView(context);
        listView.setLayoutManager(new LinearLayoutManager(context));
        adapter = new SpherDialogsAdapter(this, context, getCurrentAccount(),
                chatId -> presentFragment(new SpherChatsActivity(sessionToken, chatId, "Чат"), true));
        listView.setAdapter(adapter);
        root.addView(listView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        emptyView = new TextView(context);
        emptyView.setText("Загружаем чаты…");
        emptyView.setTextSize(14);
        emptyView.setGravity(android.view.Gravity.CENTER);
        emptyView.setVisibility(View.VISIBLE);
        root.addView(emptyView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        fragmentView = root;
        loadDialogs();
        return fragmentView;
    }

    private void loadDialogs() {
        if (sessionToken == null || sessionToken.trim().isEmpty()) {
            showEmpty("Сессия Spher не найдена. Войди снова.");
            return;
        }
        SpherDialogRepository.load(sessionToken, new SpherDialogRepository.Callback() {
            @Override
            public void onSuccess(java.util.List<SpherDialogRepository.DialogItem> dialogs) {
                if (adapter == null || listView == null) {
                    return;
                }
                adapter.setItems(dialogs);
                if (emptyView != null) {
                    emptyView.setVisibility(dialogs == null || dialogs.isEmpty() ? View.VISIBLE : View.GONE);
                    emptyView.setText("Пока нет чатов. Начни новый диалог.");
                }
            }

            @Override
            public void onError(String error) {
                showEmpty(error == null ? "Не удалось загрузить чаты Spher" : error);
            }
        });
    }

    private void showEmpty(String message) {
        if (emptyView != null) {
            emptyView.setText(message);
            emptyView.setVisibility(View.VISIBLE);
        }
    }

    @Override
    public void onFragmentDestroy() {
        adapter = null;
        listView = null;
        emptyView = null;
        super.onFragmentDestroy();
    }
}
