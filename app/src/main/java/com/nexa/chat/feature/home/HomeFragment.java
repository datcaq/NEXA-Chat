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
            Fragment screen = tab == HomeTab.CONTACTS ? contacts : tab == HomeTab.PROFILE ? profile : null;
            if (screen != null) {
                if (getChildFragmentManager().findFragmentById(containerId(tab)) == null) {
                    getChildFragmentManager().beginTransaction()
                            .replace(containerId(tab), screen).commitNow();
                }
                continue;
            }
            ViewGroup container = view.findViewById(containerId(tab));
            if (tab == HomeTab.MESSAGES && messages != null) {
                container.addView(messages, new ViewGroup.LayoutParams(-1, -1));
                continue;
            }
            if (tab == HomeTab.GROUPS && openGroups != null) {
                var button = new com.google.android.material.button.MaterialButton(requireContext());
                button.setText(R.string.home_groups);
                button.setOnClickListener(ignored -> openGroups.run());
                container.addView(button);
                continue;
            }
            View placeholder = getLayoutInflater().inflate(R.layout.home_unavailable, container, false);
            ImageView icon = placeholder.findViewById(R.id.home_unavailable_icon);
            icon.setImageResource(iconId(tab));
            TextView description = placeholder.findViewById(R.id.home_unavailable_description);
            description.setText(descriptionId(tab));
            container.addView(placeholder);
        }

        BottomNavigationView navigation = view.findViewById(R.id.home_navigation);
        navigation.setSelectedItemId(menuId(selectedTab));
        renderTab(view, navigation);
        navigation.setOnItemSelectedListener(item -> {
            for (HomeTab tab : HomeTab.values()) {
                if (menuId(tab) == item.getItemId()) {
                    if (selectedTab != tab) {
                        View panel = view.findViewById(containerId(tab));
                        panel.animate().cancel();
                        panel.setAlpha(0.75f);
                        panel.animate().alpha(1f).setDuration(150).start();
                    }
                    selectedTab = tab;
                    renderTab(view, navigation);
                    return true;
                }
            }
            return false;
        });
    }

    @Override
    public void onDestroyView() {
        if (messages != null && messages.getParent() instanceof ViewGroup) {
            ((ViewGroup) messages.getParent()).removeView(messages);
        }
        super.onDestroyView();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(TAB_KEY, selectedTab.name());
    }

    private void renderTab(View view, BottomNavigationView navigation) {
        TextView title = view.findViewById(R.id.home_tab_title);
        title.setText(navigation.getMenu().findItem(menuId(selectedTab)).getTitle());
        for (HomeTab tab : HomeTab.values()) {
            view.findViewById(containerId(tab)).setVisibility(
                    tab == selectedTab ? View.VISIBLE : View.GONE);
        }
    }

    private static int menuId(HomeTab tab) {
        switch (tab) {
            case MESSAGES: return R.id.home_tab_messages;
            case CONTACTS: return R.id.home_tab_contacts;
            case GROUPS: return R.id.home_tab_groups;
            case PROFILE: return R.id.home_tab_profile;
        }
        throw new AssertionError(tab);
    }

    private static int containerId(HomeTab tab) {
        switch (tab) {
            case MESSAGES: return R.id.home_panel_messages;
            case CONTACTS: return R.id.home_panel_contacts;
            case GROUPS: return R.id.home_panel_groups;
            case PROFILE: return R.id.home_panel_profile;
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
