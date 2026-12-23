package com.nexa.chat.feature.messaging.realtime;

import com.nexa.chat.feature.messaging.inbox.ReadCursorClient;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxRestController;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Filter;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import com.nexa.chat.ui.InboxProjectionBinding;
import java.util.UUID;
import java.util.function.Supplier;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.model.Conversation;
import com.nexa.chat.feature.messaging.repository.ConversationRepository;
import java.util.List;
import com.nexa.chat.ui.InboxFormat;
import com.nexa.chat.ui.InboxRow;
import android.widget.EditText;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Foreground list bound to the same verified scope as the chat launcher. */
public final class DirectConversationListView extends ScrollView implements AutoCloseable {
    private final ConversationRepository repository;
    private final BooleanSupplier current;
    private final Consumer<Conversation> open;
    private final LinearLayout content;
    private final Handler owner = new Handler(Looper.getMainLooper());
    private long generation;
    private boolean closed;

    public DirectConversationListView(Context context, ConversationRepository repository,
            BooleanSupplier current, Consumer<Conversation> open) {
        super(context);
        this.repository = repository;
        this.current = current;
        this.open = open;
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        addView(content);
    }

    private EditText search;
    private TextView noMatch;

    public android.view.View withSearch() {
        var layout = new LinearLayout(getContext());
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundResource(R.color.home_surface);
        search = (EditText) android.view.LayoutInflater.from(getContext())
                .inflate(R.layout.inbox_search, layout, false);
        InboxRow.adaptSearch(search);
        var searchLine = new LinearLayout(getContext());
        searchLine.setId(R.id.quick_search_line);
        searchLine.setGravity(android.view.Gravity.CENTER_VERTICAL);
        var size = (LinearLayout.LayoutParams) search.getLayoutParams();
        size.width = 0;
        size.weight = 1;
        searchLine.addView(search, size);
        layout.addView(searchLine);
        noMatch = new TextView(getContext());
        noMatch.setText(R.string.inbox_none);
        noMatch.setGravity(android.view.Gravity.CENTER);
        noMatch.setTextAppearance(R.style.NexaCaption);
        int gap = getResources().getDimensionPixelSize(R.dimen.nx_16);
        noMatch.setPadding(gap, gap, gap, gap);
        noMatch.setCompoundDrawablesWithIntrinsicBounds(0, R.drawable.nx_search, 0, 0);
        noMatch.setCompoundDrawablePadding(gap);
        noMatch.setVisibility(GONE);
        layout.addView(noMatch);
        layout.addView(this, new LinearLayout.LayoutParams(-1, 0, 1));
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(android.text.Editable value) { filter(); }
        });
        return layout;
    }

    private void filter() {
        if (search == null || !active()) return;
        String query = InboxFormat.key(search.getText().toString());
        int matches = 0, total = 0;
        for (int i = 0; i < content.getChildCount(); i++) {
            var item = content.getChildAt(i);
            if (!(item.getTag() instanceof String)) continue;
            total++;
            boolean show = ((String) item.getTag()).contains(query)
                    && (extensions != null && extensions.archived()
                        || com.nexa.chat.ui.QuickData.include(selected == Filter.ALL,
                                workOnly, Boolean.TRUE.equals(item.getTag(R.id.quick_work_mark))));
            if (show) matches++;
            item.setVisibility(show ? VISIBLE : GONE);
        }
        noMatch.setVisibility(matches == 0 && (total > 0 || (rest != null && rest.projection().valid())) ? VISIBLE : GONE);
    }

    private PremiumInboxRestController rest;
    private com.nexa.chat.feature.messaging.inbox.GlobalUnread badge;
    private com.nexa.chat.feature.messaging.inbox.PremiumInboxWire.Capabilities badgeDiscovery;
    private InboxProjectionBinding binding;
    private com.nexa.chat.feature.messaging.v4.InboxExtensions extensions;
    // Presentation only. Never shared with another list owner or a backend.
    private final java.util.Set<String> temporaryWork = new java.util.HashSet<>();
    private boolean workOnly;
    private com.nexa.chat.feature.messaging.v4.QrInvitationAdapter invitations;
    private com.nexa.chat.feature.messaging.v4.ProjectionHost projections;
    public void projections(com.nexa.chat.feature.messaging.v4.ProjectionHost value) { projections=value; }
    public com.nexa.chat.feature.messaging.v4.ProjectionHost projections() { return projections; }
    public com.nexa.chat.feature.messaging.v4.QrInvitationAdapter invitations() {
        return invitations;
    }
    private com.nexa.chat.feature.messaging.v4.PersonalQrTransport personalQr;
    private com.nexa.chat.feature.home.HomeFragment qrHome;
    private java.util.function.Supplier<com.nexa.chat.feature.messaging.v4.PersonalQrTransport> qrFactory;
    public void bindPersonalQr(com.nexa.chat.feature.home.HomeFragment home,
            com.nexa.chat.feature.auth.session.ForegroundAuthSession auth, okhttp3.OkHttpClient template) {
        if (!com.nexa.chat.BuildConfig.DEBUG || closed) return;
        qrHome = home;
        qrFactory = () -> com.nexa.chat.feature.messaging.v4.PersonalQrTransport.attach(auth,expected,template);
        if (foreground) discoverQr();
    }
    private void retireQr() {
        if (personalQr != null) personalQr.close();
        personalQr = null;
        if (invitations != null) invitations.close();
        invitations = null;
        if (qrHome != null) qrHome.bindInvitations(null);
    }
    private void discoverQr() {
        retireQr();
        if (closed || qrFactory == null || !foreground || !expected.equals(scope.get())) return;
        var transport = qrFactory.get();
        personalQr = transport;
        com.nexa.chat.feature.home.HomeFragment.identityTasks().execute(() -> {
            if (!transport.discover()) return;
            owner.post(() -> {
                if (closed || !foreground || personalQr != transport || !transport.identityEnabled(expected)
                        || !expected.equals(scope.get())) return;
                invitations = new com.nexa.chat.feature.messaging.v4.QrInvitationAdapter(
                        expected,scope,transport,System::currentTimeMillis);
                qrHome.bindInvitations(invitations);
                qrHome.bindIdentityIssuer(transport,expected);
            });
        });
    }
    private Filter selected = Filter.ALL;
    private LinearLayout filters;
    private boolean drawingPreferences, preferencesFailed;
    private boolean foreground;
    private boolean visible;

    @Override public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        if (visible == isVisible) return;
        visible = isVisible;
        if (rest == null || !foreground || closed) return;
        if (visible) resumeInbox();
        else { retireReader(); rest.invalidate(); }
    }
    private LifecycleOwner lifecycleOwner;
    private ConnectivityManager connectivity;
    private ConnectivityManager.NetworkCallback network;
    private Scope expected;
    private Supplier<Scope> scope;
    private java.util.function.BiConsumer<UUID, UUID> openGroup;

    /** Install after withSearch so legacy and snapshot rows share TV1 search and styling. */
    public void connect(LifecycleOwner lifecycle, okhttp3.Call.Factory client, okhttp3.HttpUrl origin,
            Scope expected, Supplier<Scope> scope, java.util.function.BiConsumer<UUID, UUID> openGroup) {
        this.expected = expected;
        this.scope = scope;
        this.openGroup = openGroup;
        if (com.nexa.chat.BuildConfig.DEBUG)
            badge = new com.nexa.chat.feature.messaging.inbox.GlobalUnread(client,origin,expected,scope,owner::post);
        rest = new PremiumInboxRestController(client, origin, expected, scope, this::onInbox);
        rest.useExternalPreferences();
        filters = new LinearLayout(getContext());
        filters.setVisibility(GONE);
        var strip = new android.widget.HorizontalScrollView(getContext());
        strip.setHorizontalScrollBarEnabled(false);
        strip.addView(filters);
        ((LinearLayout) getParent()).addView(strip, 1);
        filters.setPaddingRelative(dp(16), 0, dp(8), dp(4));
        addFilter(Filter.ALL, R.string.inbox_all);
        addFilter(Filter.UNREAD, R.string.inbox_unread);
        addFilter(Filter.GROUP, R.string.home_groups);
        addFilter(Filter.ALL, R.string.quick_work);
        var source = com.nexa.chat.BuildConfig.DEBUG
                ? new com.nexa.chat.feature.messaging.v4.PreferenceSource(
                        new com.nexa.chat.feature.messaging.v4.V4Http(expected,scope,client,origin,
                                owner::post,rest::invalidate),
                        rest.projection(),rest::discovery,() -> {
                            if (extensions.archived()) { selected = Filter.ALL; workOnly = false; }
                            refreshGlobalUnread();
                            refresh();
                        },
                        failure -> {
                            if (failure == 404) retireReader();
                            if (failure != 409) {
                                preferencesFailed = true;
                                status(R.string.messaging_direct_list_error, true);
                            }
                        })
                : null;
        extensions = new com.nexa.chat.feature.messaging.v4.InboxExtensions(filters, expected, scope,
                source, () -> source != null && source.archiveEnabled(), false, () -> {
            if (drawingPreferences || !foreground || !active() || !expected.equals(scope.get())
                    || !rest.projection().valid()) return;
            if (extensions.archived()) {
                selected = Filter.ALL;
                workOnly = false;
            }
            if (binding != null) binding.close();
            binding = null;
            onInbox(PremiumInboxRestController.Event.READY);
        });
        connectivity = getContext().getSystemService(ConnectivityManager.class);
        lifecycleOwner = lifecycle;
        lifecycle.getLifecycle().addObserver(observer);
    }

    private void addFilter(Filter value, int label) {
        var button = new android.widget.Button(getContext(), null, 0);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(15), dp(10), dp(15), dp(10));
        button.setStateListAnimator(null);
        button.setOnClickListener(v -> {
            if (!foreground || !active() || !expected.equals(scope.get())) return;
            if (value == Filter.UNREAD && !rest.supportsUnread()) return;
            extensions.resetFilter();
            workOnly = label == R.string.quick_work;
            selected = value;
            refresh();
        });
        var params = new LinearLayout.LayoutParams(-2, -2);
        params.setMarginEnd(dp(8));
        filters.addView(button, params);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void styleFilter(int index, boolean active) {
        var chip = (TextView) filters.getChildAt(index);
        if (chip.getTag() != null && chip.isSelected() == active) return;
        var pill = new android.graphics.drawable.GradientDrawable();
        pill.setCornerRadius(dp(64));
        if (active) {
            pill.setOrientation(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT);
            pill.setColors(new int[]{getContext().getColor(R.color.nx_outgoing),
                    getContext().getColor(R.color.nx_ink_end)});
        } else pill.setColor(getContext().getColor(R.color.nx_field));
        var inset = new android.graphics.drawable.InsetDrawable(pill, 0, dp(5), 0, dp(5));
        chip.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x24635bff), inset, null));
        chip.setGravity(android.view.Gravity.CENTER);
        chip.setPadding(dp(15), dp(10), dp(15), dp(10));
        chip.setTextColor(getContext().getColor(active ? R.color.nx_on_primary : R.color.home_text));
        if (index == 3) {
            var icon = getContext().getDrawable(R.drawable.nx_work).mutate();
            icon.setTint(chip.getCurrentTextColor());
            icon.setBounds(0,0,dp(16),dp(16));
            chip.setCompoundDrawablesRelative(icon,null,null,null);
            chip.setCompoundDrawablePadding(dp(5));
        }
        chip.setSelected(active);
        // The archive chip doubles as the return action to the main Inbox.
        chip.setEnabled(!active || index == 5);
        if (chip.getTag() != null) {
            chip.setAlpha(.74f);
            chip.animate().alpha(1f).setDuration(160).start();
        }
        chip.setTag(Boolean.TRUE);
    }

    private final DefaultLifecycleObserver observer = new DefaultLifecycleObserver() {
        @Override public void onResume(LifecycleOwner ownerActivity) {
            foreground = true;
            discoverQr();
            network = new ConnectivityManager.NetworkCallback() {
                private Network currentNetwork = connectivity.getActiveNetwork();
                @Override public void onAvailable(Network next) {
                    if (network != this || next.equals(currentNetwork)) return;
                    currentNetwork = next;
                    discoverQr();
                    refresh();
                }
                @Override public void onLost(Network lost) {
                    if (network != this || !lost.equals(currentNetwork)) return;
                    currentNetwork = null;
                    retireQr();
                    clearBadge();
                    extensions.pause();
                    retireReader();
                    rest.invalidate();
                    status(R.string.messaging_direct_list_error, true);
                }
            };
            connectivity.registerDefaultNetworkCallback(network, owner);
            resumeInbox();
        }
        @Override public void onPause(LifecycleOwner ownerActivity) { pauseInbox(); }
        @Override public void onDestroy(LifecycleOwner ownerActivity) { close(); }
    };

    private void clearBadge() {
        badgeDiscovery = null;
        if (badge!=null) badge.invalidate();
    }

    private void resumeInbox() {
        if (reader == null || !reader.resumingGroupWindow()) { refresh(); return; }
        // After SAF, ON_RESUME can precede visibility. Wait for the visibility callback.
        if (visible && !closed && rest != null) rest.refresh(selected, extensions.archivePartition());
    }

    private void pauseInbox() {
        // Retire the issuer without invalidating the independent system picker ticket.
        retireQr();
        tapped=null;
        clearBadge();
        extensions.pause();
        // A system picker or permission sheet pauses its owner before delivering a result.
        // The group window revalidates the exact period and visibility on the new socket.
        if (reader == null || !reader.resumingGroupWindow()) retireReader();
        foreground = false;
        if (network != null) connectivity.unregisterNetworkCallback(network);
        network = null;
        rest.invalidate();
    }

    private void onInbox(PremiumInboxRestController.Event event) {
        switch (event) {
            case INVALIDATED:
                preferencesFailed = false;
                extensions.invalidate();
                generation++;
                if (binding != null) binding.close();
                binding = null;
                clearRows();
                filters.setVisibility(GONE);
                noMatch.setVisibility(GONE);
                break;
            case LOADING:
                status(R.string.messaging_direct_list_loading, false);
                break;
            case UNSUPPORTED:
                clearBadge();
                retireReader();
                selected = Filter.ALL;
                workOnly = false;
                legacy();
                break;
            case FAILED:
                tapped=null;
                clearBadge();
                retireReader();
                status(R.string.messaging_direct_list_error, true);
                break;
            case READY:
                if (badge!=null && badgeDiscovery!=rest.discovery()) {
                    badgeDiscovery = rest.discovery();
                    badge.bind(badgeDiscovery);
                }
                if (!rest.supportsUnread() && selected == Filter.UNREAD) selected = Filter.ALL;
                if (reader != null && (!rest.supportsUnread()
                        || rest.projection().rows(Filter.ALL).stream().noneMatch(reader::matches)))
                    retireReader();
                clearRows();
                filters.setVisibility(VISIBLE);
                // A synchronous source can publish while subscribing. Consume it in this draw.
                drawingPreferences = true;
                try { extensions.onSnapshot(rest.projection()); } finally { drawingPreferences = false; }
                styleFilter(0, selected == Filter.ALL && !workOnly && !extensions.archived());
                styleFilter(3, workOnly);
                styleFilter(4, false);
                styleFilter(5, extensions.archived());
                filters.getChildAt(1).setVisibility(rest.supportsUnread() ? VISIBLE : GONE);
                styleFilter(1, selected == Filter.UNREAD);
                styleFilter(2, selected == Filter.GROUP);
                var state = rest.projection();
                extensions.updateBadges(state, (TextView) filters.getChildAt(1));
                renderUnread(globalUnread());
                if (preferencesFailed) {
                    status(R.string.messaging_direct_list_error, true);
                    return;
                }
                if (extensions.workLoading() && !extensions.loadFailed()) {
                    status(R.string.messaging_direct_list_loading, false);
                    return;
                }
                if (extensions.loading() || extensions.loadFailed()) {
                    status(!extensions.loadFailed() ? R.string.p1_archive_loading : R.string.p1_archive_error,
                            extensions.loadFailed());
                    return;
                }
                if(tapped!=null && foreground && visible && expected.equals(scope.get())){
                    var target=tapped;
                    tapped=null;
                    for(var row:state.rows(Filter.ALL)){
                        if(row.conversationId().equals(target.conversationId()) && row.type()==target.type()
                                && SessionAlerts.grant(row).equals(SessionAlerts.grant(target))
                                && extensions.includes(state,row)){
                            owner.post(()->{
                                if(!closed && foreground && visible && active() && expected.equals(scope.get())
                                        && state.owns(expected,row) && extensions.includes(state,row))
                                    openSnapshot(row.conversationId());
                            });
                            break;
                        }
                    }
                }
                int empty = extensions.archived() ? R.string.p1_archive_empty
                        : workOnly && !extensions.serverWork() ? R.string.quick_empty : R.string.inbox_none;
                noMatch.setText(search.length() == 0 ? empty : R.string.inbox_none);
                if (state.rows(selected).isEmpty()) {
                    noMatch.setVisibility(VISIBLE);
                    return;
                }
                binding = new InboxProjectionBinding(content, expected, state, scope,
                        (s, projection) -> active() && foreground && expected.equals(s)
                                && projection == rest.projection(),
                        row -> extensions.includes(state, row), this::openSnapshot);
                binding.bindImages(projections);
                extensions.bind(binding,state);
                if (!extensions.serverWork()) binding.bindWork(temporaryWork, this::filter);
                else temporaryWork.clear();
                binding.prepare(selected).run();
                filter();
                int y = returnScroll;
                returnScroll = 0;
                if (y > 0) post(() -> {
                    if (active() && foreground && rest.projection() == state) scrollTo(0, y);
                });
                break;
        }
    }

    private ReadCursorClient reader;

    private void retireReader() {
        if (reader != null) reader.close();
        reader = null;
    }

    public ReadCursorClient readerFor(UUID conversation, UUID lineage) {
        if (rest == null || conversation == null || lineage == null || !visible || !foreground) return null;
        for (var row : rest.projection().rows(selected)) {
            if (conversation.equals(row.conversationId()) && lineage.equals(
                    row.type() == PremiumInboxState.Type.DIRECT ? row.directAuthorityId() : row.membershipPeriod())) {
                retireReader();
                reader = rest.reader(row);
                if (reader != null) {
                    reader.onUnreadInvalidated(this::refreshGlobalUnread);
                    var bound = reader;
                    reader.onSummaryInvalidated(() -> {
                        if (reader != bound || closed || !active()) return;
                        // Retain the current chat grant. Drop the entire old page chain.
                        if (foreground && visible) rest.refresh(selected, extensions.archivePartition());
                        else rest.invalidate();
                    });
                    reader.onMembershipRetired(() -> {
                        if (reader == bound) groupChanged(conversation,lineage);
                    });
                    reader.onInvalidated(failure -> {
                        // A 401 belongs to ForegroundAuthSession. Never replay an ambiguous PUT.
                        if (failure == ReadCursorClient.Failure.SESSION) rest.invalidate();
                        else if (failure == ReadCursorClient.Failure.UNAVAILABLE) {
                            rest.invalidate();
                            status(R.string.messaging_direct_list_error, true);
                        } else refresh();
                    });
                    reader.onCommitted(() -> {
                        refreshGlobalUnread();
                        if (foreground && visible && !closed) rest.refresh(selected,extensions.archivePartition());
                    });
                }
                return reader;
            }
        }
        return null;
    }

    private int returnScroll;

    public String titleFor(UUID id, UUID lineage) {
        if (rest == null || id == null || lineage == null || !active() || !foreground
                || !expected.equals(scope.get())) return null;
        var state = rest.projection();
        for (var row : state.rows(selected)) {
            if (id.equals(row.conversationId()) && state.owns(expected, row)
                    && lineage.equals(row.type() == PremiumInboxState.Type.GROUP
                        ? row.membershipPeriod() : row.directAuthorityId())) return row.title();
        }
        return null;
    }

    private PremiumInboxState.Summary tapped;
    public void openAlert(PremiumInboxState.Summary target) {
        if(closed || !foreground || !active() || rest==null || !expected.equals(scope.get()))return;
        extensions.resetFilter();
        workOnly=false;
        selected=Filter.ALL;
        tapped=target;
        refresh();
    }
    private void openSnapshot(UUID id) {
        var state = rest.projection();
        for (var row : state.rows(selected)) {
            if (!id.equals(row.conversationId())) continue;
            returnScroll = getScrollY();
            if (row.type() == PremiumInboxState.Type.GROUP) {
                openGroup.accept(id, row.membershipPeriod());
                return;
            }
            // The grant UUID is not a peer ID. Resolve only on tap, without retaining metadata.
            long ticket = ++generation;
            repository.listConversations().whenComplete((rows, error) -> owner.post(() -> {
                if (ticket != generation || !foreground || !active() || !expected.equals(scope.get())
                        || !extensions.includes(state, row)) return;
                if (error == null) {
                    for (var direct : rows) {
                        if (id.toString().equals(direct.getId())
                                && row.directAuthorityId().equals(direct.getDirectAuthorityId())) {
                            open.accept(direct);
                            return;
                        }
                    }
                }
                refresh();
            }));
            return;
        }
    }

    public void invalidateSnapshot() {
        if (rest != null && rest.projection().valid()) rest.invalidate();
    }

    /** Called before TV1 switches back to Messages. Refresh negotiates read-cursor.v1 first. */
    public void selectUnread() {
        if (!active() || !foreground || rest == null || !expected.equals(scope.get())) return;
        extensions.resetFilter();
        workOnly = false;
        selected = Filter.UNREAD;
        if (visible) refresh();
    }

    public void bindRequests(Runnable open) { extensions.bindRequests(open); }

    private void renderUnread(Long count) {
        if (filters == null || filters.getChildCount() < 2) return;
        var label = (TextView) filters.getChildAt(1);
        String title = getContext().getString(R.string.inbox_unread);
        label.setText(count == null || count == 0 ? title : getContext().getString(
                R.string.p1_archive_badge, title, count));
    }

    /** Server total is independent of Inbox filter, partition and pagination. */
    public Long globalUnread() {
        return badge!=null && foreground && active() ? badge.value() : null;
    }

    public void observeGlobalUnread(java.util.function.Consumer<Long> listener) {
        if (badge==null) listener.accept(null);
        else badge.observe(count -> {
            renderUnread(count);
            listener.accept(count);
        });
    }

    /** Notify only the affected room. The next Inbox READY rebinds both preferences. */
    public void groupChanged(UUID group, UUID period) {
        if (closed || !foreground || !active() || rest == null) return;
        if (reader != null && reader.boundToGroup(group,period)) retireReader();
        refreshGlobalUnread();
        if (visible) rest.refresh(selected,extensions.archivePartition());
        else rest.invalidate();
    }

    public void refreshGlobalUnread() {
        if (!closed && foreground && active() && badge!=null) badge.refresh();
    }

    public void refresh() {
        retireReader();
        if (rest == null) legacy();
        else if (foreground && visible && !closed) rest.refresh(selected,extensions.archivePartition());
    }

    private void legacy() {
        if (!active()) return;
        long request = ++generation;
        status(R.string.messaging_direct_list_loading, false);
        repository.listConversations().whenComplete((rows, failure) -> owner.post(() -> {
            if (request != generation || !active()) return;
            if (failure != null) status(R.string.messaging_direct_list_error, true);
            else render(rows);
        }));
    }

    private boolean active() {
        return !closed && current.getAsBoolean();
    }

    private void render(List<Conversation> rows) {
        if (rows.isEmpty()) {
            status(R.string.messaging_direct_list_empty, false);
            return;
        }
        clearRows();
        if (noMatch != null) noMatch.setVisibility(GONE);
        var clock = java.time.Clock.systemDefaultZone();
        var locale = getResources().getConfiguration().getLocales().get(0);
        for (var row : InboxFormat.sorted(rows)) {
            var button = new InboxRow(getContext());
            String stamp = InboxFormat.timestamp(row.getUpdatedAt(), clock, locale,
                    getContext().getString(R.string.inbox_yesterday));
            button.direct(this::active, row.getTitle().trim().isEmpty()
                    ? getContext().getString(R.string.messaging_realtime_title) : row.getTitle(),
                    stamp, () -> open.accept(row));
            content.addView(button);
        }
        filter();
    }

    private void clearRows() {
        for (int i = 0; i < content.getChildCount(); i++) {
            if (content.getChildAt(i) instanceof InboxRow) ((InboxRow) content.getChildAt(i)).retire();
        }
        content.removeAllViews();
    }

    private void status(int label, boolean retry) {
        clearRows();
        if (noMatch != null) noMatch.setVisibility(GONE);
        if (label == R.string.messaging_direct_list_loading) {
            for (int i = 0; i < 3; i++) content.addView(new com.nexa.chat.ui.InboxSkeleton(getContext()));
        }
        var text = new TextView(getContext());
        text.setText(label);
        text.setTextAppearance(R.style.NexaBody);
        text.setGravity(android.view.Gravity.CENTER);
        int pad = getResources().getDimensionPixelSize(R.dimen.nx_24);
        text.setPadding(pad, pad, pad, pad);
        if (label != R.string.messaging_direct_list_loading) {
            text.setCompoundDrawablesWithIntrinsicBounds(0, retry ? R.drawable.nx_retry : R.drawable.ic_home_messages, 0, 0);
        }
        text.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(getContext().getColor(R.color.home_accent)));
        text.setCompoundDrawablePadding(pad / 2);
        text.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(text);
        if (retry) {
            var button = new Button(getContext());
            com.nexa.chat.ui.ChatStyle.action(button, 0, true);
            var retryLayout = new LinearLayout.LayoutParams(-2, -2);
            retryLayout.gravity = android.view.Gravity.CENTER_HORIZONTAL;
            button.setLayoutParams(retryLayout);
            button.setMinWidth(pad * 5);
            button.setText(R.string.messaging_realtime_retry);
            button.setOnClickListener(ignored -> {
                if (button.getParent() != content) return;
                if (extensions != null && extensions.loadFailed() && rest.projection().valid()) extensions.retry();
                else refresh();
            });
            content.addView(button);
        }
    }

    @Override public void close() {
        temporaryWork.clear();
        if (closed) return;
        closed = true;
        projections = null;
        retireQr();
        qrFactory = null;
        qrHome = null;
        if (badge!=null) badge.close();
        if (extensions != null) extensions.close();
        retireReader();
        if (rest != null) {
            lifecycleOwner.getLifecycle().removeObserver(observer);
            if (network != null) connectivity.unregisterNetworkCallback(network);
            network = null;
            foreground = false;
            rest.close();
        }
        if (search != null) search.setText("");
        generation++;
        clearRows();
        if (noMatch != null) noMatch.setVisibility(GONE);
    }
}
