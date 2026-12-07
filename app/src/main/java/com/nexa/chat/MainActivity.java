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

import com.nexa.chat.feature.messaging.realtime.DirectChatDialog;
import com.nexa.chat.feature.messaging.realtime.DirectChatViewModel;
import com.nexa.chat.feature.messaging.realtime.DirectConversationListView;
import com.nexa.chat.feature.messaging.repository.ScopedDirectConversationRepository;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import com.nexa.chat.feature.groups.GroupsIntegration;
import com.nexa.chat.feature.groups.data.GroupApi;
import com.nexa.chat.feature.groups.data.RemoteGroupRepository;
import com.nexa.chat.feature.groups.model.GroupModels;
import com.nexa.chat.feature.groups.repository.GroupRepository;
import com.nexa.chat.feature.groups.repository.PeopleDirectory;
import java.util.UUID;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;

public class MainActivity extends AppCompatActivity {
    private ForegroundAuthSession auth;
    private ForegroundShell shell;
    private Button logout;
    private SessionSnapshot mountedScope;
    private boolean showingAuth;
    private GroupsIntegration.Dependencies groups;
    private DirectChatViewModel chat;
    private DirectConversationListView messages;
    private final OkHttpClient messagingHttp = new OkHttpClient();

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
        if (mountedScope != null && (admitted == null
                || !admitted.getSessionEpoch().equals(mountedScope.getSessionEpoch())
                || !admitted.getCurrentUserId().equals(mountedScope.getCurrentUserId()))) {
            clearMessaging();
            clearGroups();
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
                || !mountedScope.getSessionEpoch().equals(admitted.getSessionEpoch())
                || !mountedScope.getCurrentUserId().equals(admitted.getCurrentUserId())) {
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
            var profile = auth.selfProfile(admitted.getCurrentUserId(), admitted.getSessionEpoch())
                    .map(com.nexa.chat.feature.profile.ProfileFragment::forVerified).orElse(null);
            if (BuildConfig.AUTH_BASE_URL.startsWith("https://")) {
                UUID user = admitted.getCurrentUserId();
                UUID epoch = admitted.getSessionEpoch();
                var current = (java.util.function.BooleanSupplier) () -> auth.isCurrentScope(user, epoch);
                var direct = new ScopedDirectConversationRepository(auth.scopedHttpClient(messagingHttp, user, epoch),
                        HttpUrl.get(BuildConfig.AUTH_BASE_URL), current);
                messages = new DirectConversationListView(this, direct, current,
                        row -> openDirectChat(admitted, UUID.fromString(row.getPeerUserId()), UUID.fromString(row.getId())));
            }
            Runnable openGroups = null;
            if (BuildConfig.AUTH_BASE_URL.startsWith("https://")) {
                var dependencies = bindGroups(admitted);
                openGroups = () -> {
                    if (groups == dependencies && dependencies.scope.hasAccess()) {
                        GroupsIntegration.open(this);
                    }
                };
            }
            getSupportFragmentManager().beginTransaction()
                    .replace(R.id.main_content, new HomeFragment(contacts, profile, messages, openGroups)).commitNow();
            if (messages != null) messages.refresh();
        }
    }

    private void openDirectChat(SessionSnapshot scope, UUID peer, UUID conversation) {
        if (!auth.isCurrentScope(scope.getCurrentUserId(), scope.getSessionEpoch())) return;
        closeChat();
        var opened = new DirectChatViewModel(auth, BuildConfig.AUTH_BASE_URL,
                scope.getCurrentUserId(), scope.getSessionEpoch(), peer, conversation);
        chat = opened;
        DirectChatDialog.show(this, opened, () -> {
            if (chat != opened) return;
            chat = null;
            if (messages != null) messages.refresh();
        });
    }

    private void closeChat() {
        var old = chat;
        chat = null;
        if (old != null) old.close();
    }

    private void clearMessaging() {
        closeChat();
        if (messages != null) messages.close();
        messages = null;
        messagingHttp.dispatcher().cancelAll();
    }

    private GroupsIntegration.Dependencies bindGroups(SessionSnapshot admitted) {
        var user = admitted.getCurrentUserId();
        var epoch = admitted.getSessionEpoch();
        var scope = new GroupsAccountScope(user, epoch,
                () -> auth.isCurrentScope(user, epoch)
                        ? GroupsAccountScope.Access.ACTIVE : GroupsAccountScope.Access.EXPIRED,
                this::runOnUiThread);
        var origin = HttpUrl.get(BuildConfig.AUTH_BASE_URL);
        var retrofit = new Retrofit.Builder().baseUrl(origin)
                .client(auth.scopedHttpClient(messagingHttp, user, epoch))
                .addConverterFactory(GsonConverterFactory.create()).build();
        // Invitation eligibility requires its own policy-filtered directory.
        PeopleDirectory directory = new PeopleDirectory() {
            @Override public String currentUserId() { return user.toString(); }
            @Override public void close() { }
            @Override public void friends(int page, GroupRepository.Result<GroupModels.Page<GroupModels.Person>> result) {
                scope.dispatch(() -> result.failure("UNAVAILABLE"));
            }
            @Override public void searchPhone(String phone, int page,
                    GroupRepository.Result<GroupModels.Page<GroupModels.Person>> result) {
                scope.dispatch(() -> result.failure("UNAVAILABLE"));
            }
        };
        groups = new GroupsIntegration.Dependencies(
                new RemoteGroupRepository(retrofit.create(GroupApi.class)), directory, null, scope);
        GroupsIntegration.install(groups);
        return groups;
    }

    private void clearGroups() {
        var previous = groups;
        groups = null;
        if (previous == null) return;
        previous.scope.close();
        if (GroupsIntegration.get() == previous) GroupsIntegration.install(null);
    }

    SessionSnapshot currentForegroundHome() {
        return shell == null ? null : shell.home().orElse(null);
    }

    @Override protected void onDestroy() {
        clearMessaging();
        clearGroups();
        if (shell != null) shell.close();
        super.onDestroy();
    }
}
