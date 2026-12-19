package com.nexa.chat.feature.messaging.v4;

import android.app.AlertDialog;
import android.content.Context;
import android.widget.*;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import com.nexa.chat.ui.InboxProjectionBinding;
import java.util.*;
import java.util.function.Supplier;

/** One TV1 filter strip. Only the server snapshot changes archive and request membership. */
public final class InboxExtensions implements AutoCloseable {
    private final Context context;
    private final Scope owner;
    private final Supplier<Scope> live;
    private final MessagingContractAdapter adapter;
    private final PreferenceSource remote;
    private Runnable openRequests;
    public void bindRequests(Runnable open) { openRequests = open; }
    private final WorkClassification work;
    private final WorkSyncAdapter sync;
    private final Runnable redraw;
    private final Button requests, archive;
    private final java.util.function.BooleanSupplier archiveGate;
    private final boolean requestsEnabled;
    private final WorkSyncAdapter.Source workSource;
    private boolean connected, failed;
    private AlertDialog dialog;
    private boolean archived, closed;
    private long generation;

    public InboxExtensions(LinearLayout strip, Scope owner, Supplier<Scope> live,
                           MessagingContractAdapter.Source source, Runnable redraw) {
        this(strip, owner, live, source, source != null, source != null, redraw);
    }

    /** Each feature is admitted separately by the authenticated transport owner. */
    public InboxExtensions(LinearLayout strip, Scope owner, Supplier<Scope> live,
                           MessagingContractAdapter.Source source, boolean allowArchive,
                           boolean allowRequests, Runnable redraw) {
        this(strip, owner, live, source, () -> allowArchive, allowRequests, redraw);
    }

    public InboxExtensions(LinearLayout strip, Scope owner, Supplier<Scope> live,
                           MessagingContractAdapter.Source source, java.util.function.BooleanSupplier allowArchive,
                           boolean allowRequests, Runnable redraw) {
        remote = source instanceof PreferenceSource ? (PreferenceSource) source : null;
        this.context = strip.getContext();
        archiveGate = () -> source != null && allowArchive.getAsBoolean();
        requestsEnabled = source != null && allowRequests;
        workSource = source instanceof WorkSyncAdapter.Source ? (WorkSyncAdapter.Source) source : null;
        this.owner = owner;
        this.live = live;
        this.redraw = redraw;
        adapter = new MessagingContractAdapter(owner,live,source);
        work = new WorkClassification(owner,live);
        sync = new WorkSyncAdapter(owner,live,work,workSource,() -> strip.post(this::render));
        requests = button(strip,R.string.v4_requests,this::requests);
        archive = button(strip,R.string.v4_archived,() -> {
            if (!archiveEnabled()) { unavailable(); return; }
            if (failed) { retry(); return; }
            if (!ready()) return;
            archived = !archived;
            if (remote != null) remote.reload();
            else render();
        });
        adapter.observe(this::render);
        adapter.onFailure(() -> {
            failed = true;
            render();
        });
    }

    public boolean archived() { return archived; }

    public Boolean archivePartition() {
        return archived && remote != null && remote.archiveEnabled() ? Boolean.TRUE : null;
    }

    public void onSnapshot(PremiumInboxState state) {
        resume();
        sync.bind(state);
    }

    public boolean workLoading() { return serverWork() && !work.available(); }

    Long visibleUnreadSubtotal(PremiumInboxState inbox) {
        return adapter.repository().visibleUnreadSubtotal(inbox);
    }
    public boolean archiveEnabled() { return active() && archiveGate.getAsBoolean(); }
    public boolean serverWork() { return active() && workSource != null && workSource.enabled(owner); }
    public boolean loadFailed() {
        return archiveEnabled() && (failed || remote != null && remote.archiveFailed());
    }
    public boolean loading() { return archiveEnabled() && !failed && !ready(); }

    public void retry() {
        if (!active()) return;
        if (remote != null) { remote.reload(); return; }
        connected = false;
        resume();
        render();
    }

    public void updateBadges(PremiumInboxState state, TextView unread) {
        if (remote == null) unread.setText(R.string.inbox_unread);
        if (!archiveEnabled() || !ready() || failed) return;
        // Only local fixtures use the visible subtotal. Runtime uses GlobalUnread exclusively.
        if (remote == null)
            unread.setText(badge(R.string.inbox_unread, adapter.repository().unread(state, false)));
        if (!adapter.repository().savingArchive())
            archive.setText(badge(R.string.v4_archived, adapter.repository().unread(state, true)));
    }

    private String badge(int label, Long total) {
        return total == null || total <= 0 ? context.getString(label)
                : context.getString(R.string.p1_archive_badge, context.getString(label), total);
    }

    private Button button(LinearLayout strip, int label, Runnable action) {
        var button = new Button(context,null,0);
        button.setText(label);
        button.setAllCaps(false);
        float density = context.getResources().getDisplayMetrics().density;
        button.setTextSize(14);
        button.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        button.setMinHeight(Math.round(48 * density));
        button.setMinimumHeight(Math.round(48 * density));
        button.setStateListAnimator(null);
        button.setOnClickListener(v -> { if (active()) action.run(); });
        var layout = new LinearLayout.LayoutParams(-2, -2);
        layout.setMarginEnd(Math.round(8 * density));
        strip.addView(button, layout);
        return button;
    }

    private boolean active() { return !closed && owner.equals(live.get()); }
    private boolean ready() { return active() && adapter.repository().unreadRequests() != null; }
    private void unavailable() { Toast.makeText(context,R.string.v4_off,Toast.LENGTH_SHORT).show(); }

    public void resume() {
        if (!archiveEnabled()) archived = false;
        if (!active() || connected || !(archiveEnabled() || requestsEnabled)) return;
        connected = true;
        failed = false;
        if (archiveEnabled()) archive.setText(R.string.p1_archive_loading);
        adapter.connect();
    }

    public void invalidate() {
        generation++;
        if (dialog != null) dialog.dismiss();
        dialog = null;
        sync.invalidate();
        if (remote != null) remote.invalidate();
        if (connected) adapter.disconnect();
        connected = failed = false;
        archive.setText(R.string.v4_archived);
        requests.setText(R.string.v4_requests);
    }

    public void pause() {
        invalidate();
        archived = false;
    }

    public void resetFilter() { archived = false; }

    private void render() {
        if (!active()) return;
        generation++;
        if (dialog != null) dialog.dismiss();
        if (archiveEnabled()) {
            int label = failed ? R.string.p1_archive_retry : !ready() ? R.string.p1_archive_loading
                    : adapter.repository().savingArchive() ? R.string.p1_archive_saving : R.string.v4_archived;
            archive.setText(label);
        }
        var count = requestsEnabled ? adapter.repository().unreadRequests() : null;
        requests.setText(context.getString(R.string.v4_requests) + (count == null ? "" : " (" + count + ")"));
        redraw.run();
    }

    public boolean includes(PremiumInboxState state, Summary row) {
        if (!active() || !state.owns(owner,row)) return false;
        if (!archiveEnabled()) return true;
        if (!ready() || failed) return false;
        return !adapter.repository().filter(state,Collections.singletonList(row),archived).isEmpty();
    }

    public void bind(InboxProjectionBinding binding, PremiumInboxState state) {
        sync.bind(state);
        if (serverWork() && work.available()) {
            binding.bindConfirmedWork(row -> work.contains(state, row), (row, value) -> {
                if (includes(state, row) && !sync.set(row, value)) unavailable();
            });
        }
        if (!archiveEnabled() || !ready() || failed || adapter.repository().savingArchive()) return;
        binding.onHold(archived ? R.string.v4_unarchive : R.string.v4_archive, row -> {
            if (!includes(state,row)) return;
            long ticket = generation;
            boolean target = !archived;
            int label = target ? R.string.v4_archive : R.string.v4_unarchive;
            dialog = new AlertDialog.Builder(context).setTitle(label)
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(label,(d,which) -> {
                        if (generation != ticket || !includes(state,row)) return;
                        if (!adapter.repository().archive(state,row,target)) failed = true;
                        render();
                    }).show();
        });
    }

    private void requests() {
        if (openRequests != null) { openRequests.run(); return; }
        if (!requestsEnabled || !ready()) { unavailable(); return; }
        long ticket = generation;
        var rows = adapter.repository().requests();
        var labels = new String[rows.size()];
        for (int i=0; i<rows.size(); i++) labels[i] = rows.get(i).sender.toString();
        var builder = new AlertDialog.Builder(context).setTitle(R.string.v4_requests);
        if (rows.isEmpty()) builder.setMessage(R.string.v4_no_requests);
        else builder.setItems(labels,(d,i) -> {
            if (!ready() || ticket != generation) return;
            var row = rows.get(i);
            dialog = new AlertDialog.Builder(context).setTitle(labels[i])
                    .setPositiveButton(R.string.v4_accept,(x,w) -> decide(ticket,row,true))
                    .setNegativeButton(R.string.v4_decline,(x,w) -> decide(ticket,row,false)).show();
        });
        dialog = builder.show();
    }

    private void decide(long ticket, MessagingContract.Request row, boolean accept) {
        if (ready() && generation == ticket && adapter.repository().requests().contains(row))
            adapter.repository().decide(row.id,accept);
    }

    public WorkClassification classification() { return work; }

    @Override public void close() {
        closed = true;
        invalidate();
        requests.setText(R.string.v4_requests);
        adapter.close();
        sync.close();
        work.close();
        if (remote != null) remote.close();
        openRequests = null;
    }
}
