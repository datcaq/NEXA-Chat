package com.nexa.chat;

import android.os.Bundle;
import com.nexa.chat.feature.privacy.DirectPrivacyGuard;
import com.nexa.chat.feature.privacy.PrivacyModel;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import androidx.lifecycle.ViewModelStore;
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
import com.nexa.chat.feature.home.SessionManagement;
import com.nexa.chat.feature.contacts.ContactsFragment;
import com.nexa.chat.feature.contacts.GroupPeopleDirectory;
import com.nexa.chat.feature.contacts.ContactsV1Wire;
import com.nexa.chat.feature.contacts.ContactsRepositoryProvider;

import com.nexa.chat.feature.messaging.realtime.DirectChatDialog;
import com.nexa.chat.feature.messaging.realtime.DirectChatViewModel;
import com.nexa.chat.feature.messaging.realtime.DirectConversationListView;
import com.nexa.chat.feature.messaging.repository.ScopedDirectConversationRepository;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import com.nexa.chat.feature.groups.GroupsIntegration;
import com.nexa.chat.feature.groupshost.GroupHostNavigator;
import com.nexa.chat.feature.groups.data.GroupApi;
import com.nexa.chat.feature.groups.data.RemoteGroupRepository;
import java.util.UUID;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;

public class MainActivity extends AppCompatActivity {
    private static final class RetainedSession {
        final ForegroundAuthSession auth;
        final SessionSnapshot scope;
        final String tab;
        final DirectChatViewModel chat;
        final ViewModelStore profileStore;
        final DirectPrivacyGuard guard;

        RetainedSession(ForegroundAuthSession auth, SessionSnapshot scope, String tab,
                        DirectChatViewModel chat, ViewModelStore profileStore, DirectPrivacyGuard guard) {
            this.guard = guard;
            this.auth = auth;
            this.scope = scope;
            this.tab = tab;
            this.chat = chat;
            this.profileStore = profileStore;
        }
    }

    private ForegroundAuthSession auth;
    private RetainedSession retained;
    private ViewModelStore profileStore;
    private volatile boolean handedOff;
    private volatile boolean bindingClosed;
    private ForegroundShell shell;
    private Button logout;
    private com.nexa.chat.feature.messaging.realtime.ForegroundSocket foregroundSocket;
    private SessionSnapshot mountedScope;
    private boolean showingAuth;
    private GroupsIntegration.Dependencies groups;
    private GroupHostNavigator groupHost;
    private DirectChatViewModel chat;
    private PrivacyModel privacy;
    private DirectPrivacyGuard guard;
    private DirectConversationListView messages;
    private com.nexa.chat.feature.auth.session.SessionRepository.Subscription inboxSession;
    // Retire idle TLS connections before the lab server closes them. Never replay scoped calls.
    private final OkHttpClient messagingHttp = new OkHttpClient.Builder()
            .connectionPool(new okhttp3.ConnectionPool(5, 10, java.util.concurrent.TimeUnit.SECONDS))
            .build();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean configured = !BuildConfig.AUTH_BASE_URL.isEmpty();
        // Always rebuild protected views from live authority, never from restored fragment state.
        super.onCreate(configured ? null : savedInstanceState);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        WindowCompat.setDecorFitsSystemWindows(getWindow(), configured);
        if (!configured) {
            setContentView(R.layout.activity_main);
            return;
        }
        try {
            retained = (RetainedSession) getLastCustomNonConfigurationInstance();
            auth = retained == null
                    ? new ForegroundAuthSession(this, BuildConfig.AUTH_BASE_URL) : retained.auth;
            auth.checkExpiry();
        } catch (IllegalArgumentException invalidOrigin) {
            setContentView(R.layout.activity_main);
            return;
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        logout = new com.google.android.material.button.MaterialButton(this, null,
                android.R.attr.borderlessButtonStyle);
        logout.setTextColor(getColor(R.color.home_accent));
        logout.setAllCaps(false);
        logout.setMinHeight(getResources().getDimensionPixelSize(R.dimen.nx_24) * 2);
        logout.setText(R.string.auth_logout);
        logout.setVisibility(View.GONE);
        var logoutLayout = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bar = new LinearLayout(this);
        bar.setId(R.id.quick_brand);
        bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        int gutter = getResources().getDimensionPixelSize(R.dimen.nx_16);
        bar.setPadding(gutter, 0, gutter / 2, 0);
        bar.setBackgroundResource(R.color.home_surface);
        var brand = new android.widget.TextView(this);
        brand.setText(R.string.home_brand);
        brand.setTextAppearance(R.style.NexaSection);
        brand.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.nx_small, 0, 0, 0);
        brand.setCompoundDrawablePadding(gutter / 2);
        bar.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(logout);
        bar.setVisibility(View.GONE);
        root.addView(bar, logoutLayout);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            var safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            int top = safe.top;
            bar.setPadding(gutter + safe.left, 0, gutter / 2 + safe.right, 0);
            if (logoutLayout.topMargin != top) {
                logoutLayout.topMargin = top;
                bar.setLayoutParams(logoutLayout);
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
        auth.observeRestore(this::renderSession);
        shell.start();
    }

    // Resizing preserves the admitted screen and its sole socket. Locale and
    // theme changes still recreate the Activity through the normal admission path.
    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        var content = findViewById(android.R.id.content);
        content.requestLayout();
        ViewCompat.requestApplyInsets(content);
    }

    private String notificationTap;
    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        notificationTap=intent.getAction();
        getWindow().getDecorView().post(this::routeNotification);
    }
    private void routeNotification(){
        if(notificationTap==null || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))return;
        String action=notificationTap;
        notificationTap=null;
        if(foregroundSocket==null || messages==null || chat!=null || bindingClosed)return;
        var target=foregroundSocket.consume(action);
        var nav=findViewById(R.id.home_tab_messages);
        if(target==null||nav==null)return;
        nav.performClick();
        var list=messages;
        nav.post(()->{if(messages==list && !bindingClosed)list.openAlert(target);});
    }
    @Override protected void onPostResume() {
        super.onPostResume();
        getWindow().getDecorView().post(this::routeNotification);
        if (auth != null) {
            auth.checkExpiry();
            renderSession();
            // Re-project local account access. Membership decisions remain server-owned.
            if (groups != null && GroupsIntegration.get() == groups) groups.scope.sessionChanged();
        }
    }

    private LinearLayout bar;
    private LinearLayout recovery;

    private void renderSession() {
        if (shell == null || bindingClosed || isDestroyed()
                || getSupportFragmentManager().isStateSaved()) return;
        SessionSnapshot admitted = shell.home().orElse(null);
        RetainedSession previousBinding = retained;
        if (admitted == null && isRetainedSessionCurrent()) {
            // Wait for this Activity's coordinator to admit the retained live session.
            return;
        }
        if (mountedScope != null && (admitted == null
                || !admitted.getSessionEpoch().equals(mountedScope.getSessionEpoch())
                || !admitted.getCurrentUserId().equals(mountedScope.getCurrentUserId()))) {
            // A recovery overlay can hide Home without stopping the fragment.
            var previous = getSupportFragmentManager().findFragmentById(R.id.main_content);
            if (previous instanceof HomeFragment) ((HomeFragment) previous).closeSecurity();
            clearMessaging();
            clearGroups();
            clearProfile();
        }
        if (admitted == null) {
            discardRetainedChat();
            var body = findViewById(R.id.main_content);
            if (auth.restoring() || auth.retryable() || auth.uncertain()) {
                if (recovery == null) {
                    recovery = new LinearLayout(this);
                    recovery.setOrientation(LinearLayout.VERTICAL);
                    ((LinearLayout) body.getParent()).addView(recovery, new LinearLayout.LayoutParams(-1, -2));
                }
                mountedScope = null;
                showingAuth = false;
                body.setVisibility(View.GONE);
                bar.setVisibility(View.VISIBLE);
                logout.setVisibility(View.VISIBLE);
                recovery.setVisibility(View.VISIBLE);
                recovery.removeAllViews();
                int space = getResources().getDimensionPixelSize(R.dimen.nx_24);
                recovery.setPadding(space, space, space, space);
                var status = new android.widget.TextView(this);
                status.setTextAppearance(R.style.NexaBody);
                status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
                status.setGravity(android.view.Gravity.CENTER);
                status.setCompoundDrawablesWithIntrinsicBounds(0, R.drawable.nx_mark, 0, 0);
                status.setCompoundDrawablePadding(space);
                status.setText(auth.restoring() ? R.string.session_restoring
                        : auth.retryable() ? R.string.session_offline : R.string.session_uncertain);
                recovery.addView(status);
                if (auth.retryable()) {
                    Button retry = new Button(this);
                    retry.setText(R.string.session_retry);
                    retry.setOnClickListener(v -> auth.restore());
                    recovery.addView(retry);
                }
                return;
            }
            // Successful restore notifies us before the posted shell admission.
            // Keep the recovery view until admission instead of inflating a transient login.
            if (mountedScope == null && recovery != null && recovery.getVisibility() == View.VISIBLE) {
                SessionSnapshot pending = auth.sessions().currentSnapshot();
                if (pending.getCurrentUserId() != null && auth.isCurrentScope(
                        pending.getCurrentUserId(), pending.getSessionEpoch())) return;
            }
            if (recovery != null) { recovery.removeAllViews(); recovery.setVisibility(View.GONE); }
            body.setVisibility(View.VISIBLE);
            if (!showingAuth) {
                showingAuth = true;
                mountedScope = null;
                bar.setVisibility(View.GONE);
                logout.setVisibility(View.GONE);
                getSupportFragmentManager().beginTransaction()
                        .replace(R.id.main_content, AuthFragment.forForeground(auth)).commitNow();
            }
        } else if (mountedScope == null
                || !mountedScope.getSessionEpoch().equals(admitted.getSessionEpoch())
                || !mountedScope.getCurrentUserId().equals(admitted.getCurrentUserId())) {
            showingAuth = false;
            if (recovery != null) { recovery.removeAllViews(); recovery.setVisibility(View.GONE); }
            findViewById(R.id.main_content).setVisibility(View.VISIBLE);
            mountedScope = admitted;
            bar.setVisibility(View.VISIBLE);
            bar.setMinimumHeight(getResources().getDimensionPixelSize(R.dimen.nx_24) * 2);
            logout.setVisibility(View.GONE);
            boolean remoteContacts = BuildConfig.CONTACTS_REMOTE && !BuildConfig.CONTACTS_DEMO
                    && auth.isCurrentScope(admitted.getCurrentUserId(), admitted.getSessionEpoch());
            var repository = remoteContacts
                    ? ContactsV1Wire.bind(BuildConfig.AUTH_BASE_URL, auth, admitted)
                    : ContactsRepositoryProvider.create(BuildConfig.CONTACTS_DEMO, admitted.getCurrentUserId());
            java.util.function.Consumer<UUID> messageFriend = remoteContacts
                    && BuildConfig.AUTH_BASE_URL.startsWith("https://")
                    ? peer -> openDirectChat(admitted, peer, null, null) : null;
            var contacts = new ContactsFragment(repository, admitted.getCurrentUserId(),
                    () -> !bindingClosed && auth.isCurrentScope(admitted.getCurrentUserId(), admitted.getSessionEpoch()),
                    BuildConfig.CONTACTS_DEMO, messageFriend);
            // Only the same verified account and epoch may inherit unsaved edits.
            boolean sameScope = previousBinding != null && previousBinding.auth == auth
                    && admitted.isAuthenticatedIn(previousBinding.scope.getSessionEpoch())
                    && admitted.getCurrentUserId().equals(previousBinding.scope.getCurrentUserId());
            if (previousBinding != null && !sameScope) previousBinding.profileStore.clear();
            profileStore = sameScope ? previousBinding.profileStore : new ViewModelStore();
            privacy = PrivacyModel.bind(profileStore, auth,
                    admitted.getCurrentUserId(), admitted.getSessionEpoch(), BuildConfig.AUTH_BASE_URL);
            if (remoteContacts) contacts.bindPrivacy(privacy);
            var profile = auth.selfProfile(admitted.getCurrentUserId(), admitted.getSessionEpoch())
                    .map(info -> com.nexa.chat.feature.profile.ProfileFragment.forVerified(
                            info, profileStore, auth, admitted.getSessionEpoch(), BuildConfig.AUTH_BASE_URL)).orElse(null);
            if (profile != null) profile.bindPrivacy(privacy);
            if (BuildConfig.AUTH_BASE_URL.startsWith("https://")) {
                UUID user = admitted.getCurrentUserId();
                UUID epoch = admitted.getSessionEpoch();
                var current = (java.util.function.BooleanSupplier) () -> !bindingClosed && auth.isCurrentScope(user, epoch);
                var direct = new ScopedDirectConversationRepository(auth.scopedHttpClient(messagingHttp, user, epoch),
                        HttpUrl.get(BuildConfig.AUTH_BASE_URL), current);
                messages = new DirectConversationListView(this, direct, current,
                        row -> openDirectChat(admitted, UUID.fromString(row.getPeerUserId()),
                                UUID.fromString(row.getId()), row.getDirectAuthorityId()));
            }
            Runnable openGroups = null;
            if (BuildConfig.AUTH_BASE_URL.startsWith("https://")) {
                var dependencies = bindGroups(admitted);
                openGroups = () -> {
                    if (groups == dependencies && GroupsIntegration.get() == dependencies
                            && dependencies.scope.hasAccess()) {
                        GroupsIntegration.open(this);
                    }
                };
            }
            View inbox = messages == null ? null : messages.withSearch();
            UUID account = admitted.getCurrentUserId();
            UUID localEpoch = admitted.getSessionEpoch();
            var sid = auth.serverSessionId(account, localEpoch);
            boolean scopedInbox = inbox != null && sid.isPresent();
            if (scopedInbox) {
                var expected = new Scope(account, localEpoch, sid.get());
                if (BuildConfig.DEBUG) {
                    foregroundSocket = com.nexa.chat.feature.messaging.realtime.ForegroundSocket.attach(
                            this, auth, expected, HttpUrl.get(BuildConfig.AUTH_BASE_URL), messagingHttp);
                }
                var navigator = groupHost;
                var list = messages;
                list.projections(new com.nexa.chat.feature.messaging.v4.ProjectionHost(
                        auth,expected,messagingHttp,HttpUrl.get(BuildConfig.AUTH_BASE_URL),
                        () -> !bindingClosed && !handedOff && auth.isCurrentScope(account,localEpoch)));
                list.connect(this, auth.scopedHttpClient(messagingHttp, account, localEpoch),
                        HttpUrl.get(BuildConfig.AUTH_BASE_URL), expected,
                        () -> !bindingClosed && !handedOff && auth.serverSessionId(account, localEpoch)
                                .filter(expected.sessionId()::equals).isPresent() ? expected : null,
                        (id, period) -> {
                            navigator.openInbox(this, id.toString(), period, () -> {
                                        list.refreshGlobalUnread();
                                        list.refresh();
                                    },
                                    com.nexa.chat.lab.ChatHost.attach(this, auth, list.readerFor(id, period)), list.titleFor(id, period));
                            if (navigator.hasWindow()) list.invalidateSnapshot();
                        });
                if(foregroundSocket!=null)foregroundSocket.observeInbox(()->{
                    if(messages==list && !handedOff && !bindingClosed
                            && auth.isCurrentScope(account,localEpoch)){
                        list.refreshGlobalUnread();
                        list.refresh();
                    }
                });
                privacy.observeInbox(list::refresh);
                inboxSession = auth.sessions().observe(this::runOnUiThread, ignored -> {
                    if (messages == list && !auth.serverSessionId(account, localEpoch)
                            .filter(expected.sessionId()::equals).isPresent()) list.close();
                });
            }
            var home = new HomeFragment(contacts, profile, inbox, openGroups);
            if (scopedInbox) {
                ForegroundAuthSession securityOwner = auth;
                var mainExecutor = androidx.core.content.ContextCompat.getMainExecutor(getApplicationContext());
                home.bindSecurity(() -> new SessionManagement(
                        securityOwner.scopedHttpClient(messagingHttp, account, localEpoch),
                        HttpUrl.get(BuildConfig.AUTH_BASE_URL), sid.get(),
                        () -> securityOwner.serverSessionId(account, localEpoch).filter(sid.get()::equals).isPresent(),
                        mainExecutor, securityOwner::logout));
                if (BuildConfig.DEBUG) {
                    // Keep the auth exchange independent of the Activity's messaging dispatcher.
                    var template = messagingHttp.newBuilder().dispatcher(new okhttp3.Dispatcher()).build();
                    home.bindPassword(() -> securityOwner.passwordChange(template, account, localEpoch).orElse(null));
                }
                home.bindUnread(messages::selectUnread);
                home.bindGlobalUnread(messages);
                messages.bindRequests(home::openRequests);
                home.bindInvitations(messages.invitations());
                messages.bindPersonalQr(home,auth,messagingHttp);
                home.bindGroupScan(messages.projections(),messages::refresh);
                contacts.bindProjections(messages.projections());
            }
            home.bindQuickActions(() -> !bindingClosed && mountedScope == admitted
                    && auth.isCurrentScope(account, localEpoch));
            home.bindMenu(() -> {
                if (!bindingClosed && mountedScope == admitted && auth.isCurrentScope(account, localEpoch)) {
                    shell.logout();
                    renderSession();
                }
            }, () -> {
                if (groups != null && groups == GroupsIntegration.get() && groups.scope.hasAccess()
                        && !bindingClosed && auth.isCurrentScope(account, localEpoch)) {
                    startActivity(new android.content.Intent(this,
                            com.nexa.chat.feature.groups.ui.GroupsActivity.class).putExtra("openCreate", true));
                }
            });
            if (sameScope) {
                home.selectInitialTab(previousBinding.tab);
            }
            try {
                getSupportFragmentManager().beginTransaction()
                        .replace(R.id.main_content, home).commitNow();
                if (previousBinding != null) {
                    retained = null;
                    var previousGuard = previousBinding.guard;
                    var model = previousBinding.chat;
                    if (previousGuard == null) {
                        reattachMessaging(admitted, model);
                    } else if (model == null || !previousGuard.current(privacy,
                            admitted.getCurrentUserId(), admitted.getSessionEpoch())) {
                        previousGuard.close();
                        if (model != null) model.close();
                    } else {
                        // Preserve ownership through a second rotation while rechecking.
                        chat = model;
                        guard = previousGuard;
                        previousGuard.recheck(this, () -> {
                            if (bindingClosed || handedOff || chat != model || guard != previousGuard) return;
                            chat = null;
                            guard = null;
                            try {
                                reattachMessaging(admitted, model);
                            } finally {
                                if (chat == model) guard = previousGuard;
                                else previousGuard.close();
                            }
                        });
                    }
                }
                if (messages != null && !scopedInbox) messages.refresh();
            } finally {
                discardRetainedChat();
            }
        }
    }

    private void openDirectChat(SessionSnapshot scope, UUID peer, UUID conversation, UUID expectedGrant) {
        if (bindingClosed || mountedScope != scope || peer.equals(scope.getCurrentUserId())
                || !auth.isCurrentScope(scope.getCurrentUserId(), scope.getSessionEpoch())) return;
        if (privacy == null || !privacy.permitsOpenAttempt(scope.getCurrentUserId(),
                scope.getSessionEpoch(), peer) || (groupHost != null && groupHost.hasWindow())) return;
        var opened = new DirectChatViewModel(auth, BuildConfig.AUTH_BASE_URL,
                scope.getCurrentUserId(), scope.getSessionEpoch(), peer, conversation, expectedGrant);
        if (messages != null) opened.bindReader(com.nexa.chat.lab.ChatHost.attach(
                this, auth, messages.readerFor(conversation, expectedGrant)));
        reattachMessaging(scope, opened, messages == null ? null : messages.titleFor(conversation, expectedGrant));
        if (chat == opened) {
            if (messages != null) messages.invalidateSnapshot();
            guard = new DirectPrivacyGuard(privacy, scope.getCurrentUserId(),
                    scope.getSessionEpoch(), peer, opened::close);
        }
    }

    private DirectChatViewModel detachMessagingForRecreation(SessionSnapshot admitted) {
        var candidate = chat;
        if (candidate == null) return null;
        if (!candidate.canReattach(auth, admitted)) {
            closeChat();
            return null;
        }
        chat = null;
        candidate.detachForRecreation();
        return candidate;
    }

    private void reattachMessaging(SessionSnapshot admitted, DirectChatViewModel candidate) {
        reattachMessaging(admitted, candidate, null);
    }

    private void reattachMessaging(SessionSnapshot admitted, DirectChatViewModel candidate, String title) {
        if (candidate == null) return;
        if (bindingClosed || isFinishing() || isDestroyed() || mountedScope != admitted
                || !candidate.canReattach(auth, currentForegroundHome())
                || !candidate.canReattach(auth, admitted)) {
            candidate.close();
            return;
        }
        closeChat();
        chat = candidate;
        boolean presented = false;
        try {
            DirectChatDialog.show(this, candidate, title, () -> {
                if (chat != candidate) return;
                releaseGuard();
                chat = null;
                if (messages != null) messages.refresh();
            });
            presented = candidate.canReattach(auth, admitted);
        } finally {
            if (!presented) closeChat();
        }
    }

    private void discardRetainedChat() {
        var abandoned = retained;
        retained = null;
        if (abandoned != null && abandoned.guard != null) abandoned.guard.close();
        if (abandoned != null) abandoned.profileStore.clear();
        if (abandoned != null && abandoned.chat != null) abandoned.chat.close();
    }

    private void releaseGuard() {
        if (guard != null) guard.close();
        guard = null;
    }

    private void closeChat() {
        releaseGuard();
        var old = chat;
        chat = null;
        if (old != null) old.close();
    }

    private void clearMessaging() {
        if (foregroundSocket != null) {
            foregroundSocket.detach(this, handedOff);
            foregroundSocket = null;
        }
        closeChat();
        if (inboxSession != null) inboxSession.close();
        inboxSession = null;
        if (privacy != null) privacy.observeInbox(null);
        if (messages != null) messages.close();
        messages = null;
        messagingHttp.dispatcher().cancelAll();
    }

    private GroupsIntegration.Dependencies bindGroups(SessionSnapshot admitted) {
        var user = admitted.getCurrentUserId();
        var epoch = admitted.getSessionEpoch();
        var scope = new GroupsAccountScope(user, epoch,
                () -> !bindingClosed && !handedOff && auth.isCurrentScope(user, epoch)
                        ? GroupsAccountScope.Access.ACTIVE : GroupsAccountScope.Access.EXPIRED,
                this::runOnUiThread);
        var origin = HttpUrl.get(BuildConfig.AUTH_BASE_URL);
        var retrofit = new Retrofit.Builder().baseUrl(origin)
                .client(auth.scopedHttpClient(messagingHttp, user, epoch))
                .addConverterFactory(GsonConverterFactory.create()).build();
        groupHost = new GroupHostNavigator(scope, auth, messagingHttp, origin,
                () -> !bindingClosed && !handedOff && (chat == null || !chat.canReattach(auth, admitted)));
        groups = new GroupsIntegration.Dependencies(
                new RemoteGroupRepository(retrofit.create(GroupApi.class), scope,
                        auth.serverSessionId(user, epoch).orElse(null), BuildConfig.STAGE_GROUP_LIFECYCLE,
                        () -> {
                            if (messages != null && scope.hasAccess()) {
                                messages.refreshGlobalUnread();
                                messages.refresh();
                            }
                        }),
                new GroupPeopleDirectory(retrofit, scope), groupHost, scope);
        if (BuildConfig.STAGE_GROUP_QR) auth.serverSessionId(user,epoch).ifPresent(sid ->
                groups.projections = new com.nexa.chat.feature.messaging.v4.ProjectionHost(
                        auth,new Scope(user,epoch,sid),messagingHttp,origin,
                        () -> !bindingClosed && !handedOff && scope.hasAccess()));
        GroupsIntegration.install(groups);
        return groups;
    }

    private void clearGroups() {
        if (groupHost != null) groupHost.close();
        groupHost = null;
        var previous = groups;
        groups = null;
        if (previous == null) return;
        previous.scope.close();
        if (GroupsIntegration.get() == previous) GroupsIntegration.install(null);
    }

    /** Current verified presentation scope for owner modules reattaching a fresh view. */
    public SessionSnapshot currentForegroundHome() {
        return shell == null ? null : shell.home().orElse(null);
    }

    private boolean isRetainedSessionCurrent() {
        return retained != null && auth.isCurrentScope(
                retained.scope.getCurrentUserId(), retained.scope.getSessionEpoch());
    }

    @Override public Object onRetainCustomNonConfigurationInstance() {
        if (isFinishing() || !isChangingConfigurations()) return null;
        if (isRetainedSessionCurrent()) {
            // A second configuration change can happen before the new shell has mounted Home.
            var handoff = retained;
            retained = null;
            handedOff = true;
            return handoff;
        }
        SessionSnapshot scope = currentForegroundHome();
        if (scope == null) return null;
        var fragment = getSupportFragmentManager().findFragmentById(R.id.main_content);
        if (!(fragment instanceof HomeFragment)) return null;
        var candidate = detachMessagingForRecreation(scope);
        handedOff = true;
        var transferred = guard;
        guard = null;
        return new RetainedSession(auth, scope, ((HomeFragment) fragment).selectedTab(),
                candidate, profileStore, transferred);
    }

    private void clearProfile() {
        privacy = null;
        if (profileStore != null) profileStore.clear();
        profileStore = null;
    }

    @Override protected void onDestroy() {
        bindingClosed = true;
        discardRetainedChat();
        clearMessaging();
        clearGroups();
        if (!handedOff) clearProfile();
        if (shell != null) shell.close();
        if (auth != null) auth.observeRestore(null);
        if (auth != null && !handedOff) auth.close();
        super.onDestroy();
    }
}
