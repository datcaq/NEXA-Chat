package com.nexa.chat.feature.home;

import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.nexa.chat.R;

/** Home surface for a future authenticated host. Session and module wiring belong to the host. */
public final class HomeFragment extends Fragment {
    private static final String TAB_KEY = "home.selectedTab";

    private final QuickActions quick = new QuickActions(this);
    final RequestPanel requests = new RequestPanel(this, () -> quick.current.getAsBoolean());

    public void openRequests() {
        if (isResumed() && getView() != null) requests.open();
    }

    public void bindQuickActions(java.util.function.BooleanSupplier current) {
        quick.current = current;
    }

    private Runnable signOut, create;
    private java.util.function.Supplier<SessionManagement> securityFactory;
    private AccountSecurity security;
    private java.util.function.Supplier<com.nexa.chat.feature.auth.session.PasswordChange> passwordFactory;
    private com.nexa.chat.feature.messaging.realtime.DirectConversationListView unreadOwner;

    public void bindPassword(java.util.function.Supplier<com.nexa.chat.feature.auth.session.PasswordChange> factory) {
        passwordFactory = factory;
    }

    public void bindGlobalUnread(com.nexa.chat.feature.messaging.realtime.DirectConversationListView list) {
        unreadOwner = list;
    }

    public void bindSecurity(java.util.function.Supplier<SessionManagement> factory) {
        securityFactory = factory;
    }

    void security(Runnable profile, Runnable privacy) {
        if (security != null) security.close();
        security = new AccountSecurity(this, securityFactory == null ? null : securityFactory.get(),
                passwordFactory, profile, privacy);
    }

    public void closeSecurity() {
        requests.clear();
        if (security != null) {
            security.close();
            security = null;
        }
    }

    @Override public void onStop() {
        closeSecurity();
        super.onStop();
    }

    private androidx.activity.OnBackPressedCallback back;

    public void bindMenu(Runnable signOut, Runnable create) {
        this.signOut = signOut;
        this.create = create;
    }

    private HomeTab selectedTab = HomeTab.MESSAGES;

    private final Fragment contacts;
    private final Fragment profile;
    private final View messages;
    private final Runnable openGroups;

    public HomeFragment() {
        this(null);
    }

    public HomeFragment(@Nullable Fragment contacts) {
        this(contacts, null);
    }

    public HomeFragment(@Nullable Fragment contacts, @Nullable Fragment profile) {
        this(contacts, profile, null);
    }

    public HomeFragment(@Nullable Fragment contacts, @Nullable Fragment profile, @Nullable View messages) {
        this(contacts, profile, messages, null);
    }

    public HomeFragment(@Nullable Fragment contacts, @Nullable Fragment profile,
                        @Nullable View messages, @Nullable Runnable openGroups) {
        super(R.layout.fragment_home);
        this.openGroups = openGroups;
        this.messages = messages;
        this.profile = profile;
        this.contacts = contacts;
    }

    void openInvitationQr(@Nullable Runnable groups) {
        quick.invitationMenu(groups);
    }

    private Runnable unread;
    public void bindGroupScan(com.nexa.chat.feature.messaging.v4.ProjectionHost host, Runnable refresh) {
        quick.clearGroup();
        quick.groupScan=host;
        quick.refreshGroups=refresh;
    }

    private static final java.util.concurrent.Executor IDENTITY_TASKS =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r,"nexa-identity"));
    public static java.util.concurrent.Executor identityTasks() { return IDENTITY_TASKS; }

    public void bindInvitations(com.nexa.chat.feature.messaging.v4.QrInvitationAdapter adapter) {
        if (quick.invitations != adapter) {
            if (quick.invitations != null) quick.retirePersonal();
            quick.issuer = null;
            quick.issuerScope = null;
        }
        quick.invitations = adapter;
    }

    /** Supply only after authenticated capability discovery, for this Home session. */
    public void bindIdentityIssuer(
            com.nexa.chat.feature.messaging.v4.Package2Ports.Identity issuer,
            com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope scope) {
        quick.issuer = issuer;
        quick.issuerScope = scope;
    }

    public void bindUnread(Runnable action) { unread = action; }

    public String selectedTab() { return selectedTab.name(); }

    public void selectInitialTab(@NonNull String tab) { selectedTab = HomeTab.restore(tab); }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            selectedTab = HomeTab.restore(savedInstanceState.getString(TAB_KEY));
        }
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        for (HomeTab tab : HomeTab.values()) {
            if (tab == HomeTab.MENU) continue;
            Fragment screen = tab == HomeTab.CONTACTS ? contacts : tab == HomeTab.PROFILE ? profile : null;
            if (screen != null) continue; // Mount only when needed by the tab or account menu.
            ViewGroup container = view.findViewById(containerId(tab));
            if (tab == HomeTab.MESSAGES && messages != null) {
                container.addView(messages, new ViewGroup.LayoutParams(-1, -1));
                continue;
            }
            if (tab == HomeTab.GROUPS && openGroups != null) continue;
            View placeholder = getLayoutInflater().inflate(R.layout.home_unavailable, container, false);
            ImageView icon = placeholder.findViewById(R.id.home_unavailable_icon);
            icon.setImageResource(iconId(tab));
            TextView description = placeholder.findViewById(R.id.home_unavailable_description);
            description.setText(descriptionId(tab));
            container.addView(placeholder);
        }

        BottomNavigationView navigation = view.findViewById(R.id.home_navigation);
        if (unreadOwner != null) {
            unreadOwner.observeGlobalUnread(value -> {
                if (getView() == view) NavigationUnread.show(navigation, value);
            });
            NavigationUnread.show(navigation, unreadOwner.globalUnread());
        }
        back = new androidx.activity.OnBackPressedCallback(false) {
            @Override public void handleOnBackPressed() {
                navigation.setSelectedItemId(R.id.home_tab_menu);
            }
        };
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), back);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(navigation, (v, insets) -> {
            var bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()
                    | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            var margins = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
            int bottom = bars.bottom + Math.round(9 * getResources().getDisplayMetrics().density);
            if (margins.bottomMargin != bottom) {
                margins.bottomMargin = bottom;
                v.setLayoutParams(margins);
            }
            v.setVisibility(insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) ? View.GONE : View.VISIBLE);
            return insets;
        });
        navigation.setSelectedItemId(menuId(selectedTab));
        renderTab(view, navigation);
        navigation.setOnItemSelectedListener(item -> {
            for (HomeTab tab : HomeTab.values()) {
                if (tab != HomeTab.GROUPS && tab != HomeTab.PROFILE && menuId(tab) == item.getItemId()) {
                    if (selectedTab != tab) {
                        View panel = view.findViewById(containerId(tab));
                        panel.animate().cancel();
                        panel.setAlpha(0.75f);
                        panel.animate().alpha(1f).setDuration(150).start();
                    }
                    boolean returning = tab == HomeTab.CONTACTS && selectedTab != tab
                            && contacts instanceof com.nexa.chat.feature.contacts.ContactsFragment
                            && contacts.getView() != null;
                    selectedTab = tab;
                    renderTab(view, navigation);
                    if (returning) ((com.nexa.chat.feature.contacts.ContactsFragment) contacts).refreshPeople();
                    return true;
                }
            }
            return false;
        });
    }

    @Override public void onResume() {
        super.onResume();
        quick.resume();
        refreshAlertStatus();
    }

    private void refreshAlertStatus(){
        if(getView()==null)return;
        android.widget.TextView label=getView().findViewById(R.id.alert_summary);
        if(label!=null)label.setText(com.nexa.chat.feature.messaging.realtime.SessionAlerts.status(requireContext()));
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){
        super.onRequestPermissionsResult(code,permissions,results);
        if(code==641)refreshAlertStatus();
    }
    @Override public void onPause() {
        quick.pause();
        super.onPause();
    }

    @Override public void onConfigurationChanged(@NonNull android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        if (getView() == null) return;
        View title = getView().findViewById(R.id.home_tab_title);
        quick.position(getView());
        boolean compact = config.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                && selectedTab != HomeTab.PROFILE && selectedTab != HomeTab.GROUPS;
        ((View) title.getParent()).setVisibility(compact ? View.GONE : View.VISIBLE);
    }

    @Override
    public void onDestroyView() {
        if (unreadOwner != null) unreadOwner.observeGlobalUnread(ignored -> {});
        closeSecurity();
        if (messages != null && messages.getParent() instanceof ViewGroup) {
            ((ViewGroup) messages.getParent()).removeView(messages);
        }
        quick.release();
        super.onDestroyView();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(TAB_KEY, selectedTab.name());
    }

    private void mountChild(HomeTab tab, Fragment child) {
        if (child == null) return;
        var manager = getChildFragmentManager();
        if (!manager.isStateSaved() && manager.findFragmentById(containerId(tab)) == null) {
            manager.beginTransaction().replace(containerId(tab), child).commitNow();
        }
    }

    private void renderTab(View view, BottomNavigationView navigation) {
        // Menu reads the profile identity and the outgoing block list.
        if (selectedTab == HomeTab.CONTACTS || selectedTab == HomeTab.MENU)
            mountChild(HomeTab.CONTACTS, contacts);
        if (selectedTab == HomeTab.PROFILE || selectedTab == HomeTab.MENU)
            mountChild(HomeTab.PROFILE, profile);
        TextView title = view.findViewById(R.id.home_tab_title);
        boolean detail = selectedTab == HomeTab.PROFILE || selectedTab == HomeTab.GROUPS;
        back.setEnabled(detail);
        ((View) title.getParent()).setBackgroundResource(
                selectedTab == HomeTab.MESSAGES ? R.color.home_surface : R.color.home_background);
        quick.position(view);
        quick.render(view, selectedTab == HomeTab.MESSAGES, contacts != null, create);
        ((View) title.getParent()).setVisibility(!detail && getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE ? View.GONE : View.VISIBLE);
        title.setText(selectedTab == HomeTab.PROFILE ? getString(R.string.home_profile)
                : selectedTab == HomeTab.GROUPS ? getString(R.string.home_groups)
                : navigation.getMenu().findItem(menuId(selectedTab)).getTitle());
        title.setCompoundDrawablesRelativeWithIntrinsicBounds(detail ? R.drawable.nx_chat_back : 0, 0, 0, 0);
        title.setCompoundDrawablePadding(getResources().getDimensionPixelSize(R.dimen.nx_16));
        title.setOnClickListener(detail ? v -> navigation.setSelectedItemId(R.id.home_tab_menu) : null);
        ViewGroup menu = view.findViewById(R.id.home_panel_menu);
        menu.removeAllViews();
        if (selectedTab == HomeTab.MENU) {
            var panel = new AccountMenu(this, menu);
            Runnable unreadAction = unread;
            Runnable openUnread = unreadAction == null ? null : () -> {
                if (getView() != view || selectedTab != HomeTab.MENU || unreadAction != unread) return;
                unreadAction.run();
                navigation.setSelectedItemId(R.id.home_tab_messages);
            };
            panel.populate(profile, contacts, openGroups == null ? () -> detail(HomeTab.GROUPS, view, navigation) : openGroups,
                    openGroups == null ? null : create, signOut,
                    () -> detail(HomeTab.PROFILE, view, navigation),
                    id -> {
                        detail(HomeTab.PROFILE, view, navigation);
                        reveal(view, id);
                    }, id -> {
                        navigation.setSelectedItemId(R.id.home_tab_contacts);
                        if (id == R.id.contacts_invitation_title) view.findViewById(R.id.contacts_received).performClick();
                        reveal(view, id);
                    }, openUnread);
        }
        for (HomeTab tab : HomeTab.values()) {
            view.findViewById(containerId(tab)).setVisibility(
                    tab == selectedTab ? View.VISIBLE : View.GONE);
        }
    }

    private void detail(HomeTab tab, View view, BottomNavigationView navigation) {
        selectedTab = tab;
        renderTab(view, navigation);
    }

    private static void reveal(View root, int id) {
        View target = root.findViewById(id);
        if (target != null) target.post(() -> {
            if (target.isShown()) target.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, target.getWidth(), target.getHeight()), true);
        });
    }

    private static int menuId(HomeTab tab) {
        switch (tab) {
            case MESSAGES: return R.id.home_tab_messages;
            case CONTACTS: return R.id.home_tab_contacts;
            case MENU: case GROUPS: case PROFILE: return R.id.home_tab_menu;
        }
        throw new AssertionError(tab);
    }

    private static int containerId(HomeTab tab) {
        switch (tab) {
            case MESSAGES: return R.id.home_panel_messages;
            case CONTACTS: return R.id.home_panel_contacts;
            case GROUPS: return R.id.home_panel_groups;
            case PROFILE: return R.id.home_panel_profile;
            case MENU: return R.id.home_panel_menu;
        }
        throw new AssertionError(tab);
    }

    private static int descriptionId(HomeTab tab) {
        switch (tab) {
            case MESSAGES: return R.string.home_unavailable_messages;
            case CONTACTS: return R.string.home_unavailable_contacts;
            case GROUPS: return R.string.home_unavailable_groups;
            case PROFILE: return R.string.home_unavailable_profile;
        }
        throw new AssertionError(tab);
    }

    private static int iconId(HomeTab tab) {
        switch (tab) {
            case MESSAGES: return R.drawable.ic_home_messages;
            case CONTACTS: return R.drawable.ic_home_contacts;
            case GROUPS: return R.drawable.ic_home_groups;
            case PROFILE: return R.drawable.ic_home_profile;
        }
        throw new AssertionError(tab);
    }
}
