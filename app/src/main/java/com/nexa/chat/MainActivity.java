package com.nexa.chat;

import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.FragmentContainerView;
import com.nexa.chat.core.session.ForegroundShell;
import com.nexa.chat.feature.auth.AuthFragment;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.auth.session.SessionSnapshot;
import com.nexa.chat.feature.home.HomeFragment;
import com.nexa.chat.feature.contacts.ContactsFragment;
import com.nexa.chat.feature.contacts.ContactsV1Wire;
import com.nexa.chat.feature.contacts.ContactsRepositoryProvider;

public class MainActivity extends AppCompatActivity {
    private ForegroundAuthSession auth;
    private ForegroundShell shell;
    private Button logout;
    private SessionSnapshot mountedScope;
    private boolean showingAuth;
    private com.nexa.chat.feature.messaging.realtime.DirectChatViewModel chat;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean configured = !BuildConfig.AUTH_BASE_URL.isEmpty();
        // The foreground runtime has no restored authority. Never restore a protected fragment.
        super.onCreate(configured ? null : savedInstanceState);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        WindowCompat.setDecorFitsSystemWindows(getWindow(), configured);
        if (!configured) {
            setContentView(R.layout.activity_main);
            return;
        }
        try {
            auth = new ForegroundAuthSession(BuildConfig.AUTH_BASE_URL);
        } catch (IllegalArgumentException invalidOrigin) {
            setContentView(R.layout.activity_main);
            return;
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        logout = new Button(this);
        logout.setText(R.string.auth_logout);
        logout.setVisibility(View.GONE);
        var logoutLayout = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        root.addView(logout, logoutLayout);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            int top = insets.getInsets(WindowInsetsCompat.Type.systemBars()).top;
            if (logoutLayout.topMargin != top) {
                logoutLayout.topMargin = top;
                logout.setLayoutParams(logoutLayout);
            }
            return insets;
        });
        FragmentContainerView body = new FragmentContainerView(this);
        body.setId(R.id.main_content);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        shell = new ForegroundShell(auth, body::post, this::renderSession);
        logout.setOnClickListener(view -> {
            shell.logout();
            renderSession();
        });
        shell.start();
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        if (auth != null) {
            auth.checkExpiry();
            renderSession();
        }
    }

    private void renderSession() {
        if (shell == null || isDestroyed() || getSupportFragmentManager().isStateSaved()) return;
        SessionSnapshot admitted = shell.home().orElse(null);
        if (chat != null && (admitted == null || mountedScope == null
                || !admitted.getSessionEpoch().equals(mountedScope.getSessionEpoch()))) {
            chat.close();
            chat = null;
        }
        if (admitted == null) {
            if (!showingAuth) {
                showingAuth = true;
                mountedScope = null;
                logout.setVisibility(View.GONE);
                getSupportFragmentManager().beginTransaction()
                        .replace(R.id.main_content, AuthFragment.forForeground(auth)).commitNow();
            }
        } else if (mountedScope == null
                || !mountedScope.getSessionEpoch().equals(admitted.getSessionEpoch())) {
            showingAuth = false;
            mountedScope = admitted;
            logout.setVisibility(View.VISIBLE);
            var repository = BuildConfig.CONTACTS_REMOTE && !BuildConfig.CONTACTS_DEMO
                    && auth.isCurrentScope(admitted.getCurrentUserId(), admitted.getSessionEpoch())
                    ? ContactsV1Wire.bind(BuildConfig.AUTH_BASE_URL, auth, admitted)
                    : ContactsRepositoryProvider.create(BuildConfig.CONTACTS_DEMO, admitted.getCurrentUserId());
            var contacts = new ContactsFragment(repository, admitted.getCurrentUserId(),
                    () -> auth.isCurrentScope(admitted.getCurrentUserId(), admitted.getSessionEpoch()),
                    BuildConfig.CONTACTS_DEMO);
            if (BuildConfig.CONTACTS_REMOTE && !BuildConfig.CONTACTS_DEMO
                    && BuildConfig.AUTH_BASE_URL.startsWith("https://")) {
                contacts.setDirectChatAction(peer -> openDirectChat(admitted, peer));
            }
            getSupportFragmentManager().beginTransaction()
                    .replace(R.id.main_content, new HomeFragment(contacts)).commitNow();
        }
    }

    private void openDirectChat(SessionSnapshot scope, java.util.UUID peer) {
        if (!auth.isCurrentScope(scope.getCurrentUserId(), scope.getSessionEpoch())) return;
        if (chat != null) chat.close();
        chat = new com.nexa.chat.feature.messaging.realtime.DirectChatViewModel(auth,
                BuildConfig.AUTH_BASE_URL, scope.getCurrentUserId(), scope.getSessionEpoch(), peer);
        com.nexa.chat.feature.messaging.realtime.DirectChatDialog.show(this, chat);
    }

    SessionSnapshot currentForegroundHome() {
        return shell == null ? null : shell.home().orElse(null);
    }

    @Override protected void onDestroy() {
        if (chat != null) chat.close();
        if (shell != null) shell.close();
        super.onDestroy();
    }
}
