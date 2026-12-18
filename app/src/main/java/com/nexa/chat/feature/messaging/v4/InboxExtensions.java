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
    private final WorkClassification work;
    private final WorkSyncAdapter sync;
    private final Runnable redraw;
    private final Button requests, archive, classified;
    private AlertDialog dialog;
    private boolean archived, workOnly, closed;
    private long generation;

    public InboxExtensions(LinearLayout strip, Scope owner, Supplier<Scope> live,
                           MessagingContractAdapter.Source source, Runnable redraw) {
        this.context = strip.getContext();
        this.owner = owner;
        this.live = live;
        this.redraw = redraw;
        adapter = new MessagingContractAdapter(owner,live,source);
        work = new WorkClassification(owner,live);
        sync = new WorkSyncAdapter(owner,live,work,
                source instanceof WorkSyncAdapter.Source ? (WorkSyncAdapter.Source)source : null,
                () -> strip.post(this::render));
        requests = button(strip,R.string.v4_requests,this::requests);
        archive = button(strip,R.string.v4_archived,() -> {
            if (!ready()) { unavailable(); return; }
            archived = !archived;
            workOnly = false;
            render();
        });
        classified = button(strip,R.string.v4_work,() -> {
            if (!work.available()) { unavailable(); return; }
            workOnly = !workOnly;
            archived = false;
            render();
        });
        // The host supplies a local-only chip until a Work source is bound.
        if (!(source instanceof WorkSyncAdapter.Source)) classified.setVisibility(android.view.View.GONE);
        adapter.observe(this::render);
    }

    private Button button(LinearLayout strip, int label, Runnable action) {
        var button = new Button(context,null,0);
        button.setText(label);
        button.setAllCaps(false);
        button.setMinHeight(Math.round(48 * context.getResources().getDisplayMetrics().density));
        button.setOnClickListener(v -> { if (active()) action.run(); });
        strip.addView(button);
        return button;
    }

    private boolean active() { return !closed && owner.equals(live.get()); }
    private boolean ready() { return active() && adapter.repository().unreadRequests() != null; }
    private void unavailable() { Toast.makeText(context,R.string.v4_off,Toast.LENGTH_SHORT).show(); }

    public void resume() { if (active()) adapter.connect(); }

    public void invalidate() {
        generation++;
        if (dialog != null) dialog.dismiss();
        dialog = null;
        sync.invalidate();
        workOnly = false;
    }

    public void pause() {
        invalidate();
        adapter.disconnect();
        requests.setText(R.string.v4_requests);
        archived = false;
    }

    public void resetFilter() { archived = workOnly = false; }

    private void render() {
        if (!active()) return;
        generation++;
        if (dialog != null) dialog.dismiss();
        var count = adapter.repository().unreadRequests();
        requests.setText(context.getString(R.string.v4_requests) + (count == null ? "" : " (" + count + ")"));
        redraw.run();
    }

    public boolean includes(PremiumInboxState state, Summary row) {
        if (!active() || !state.owns(owner,row)) return false;
        if (workOnly && !work.contains(state,row)) return false;
        if (!ready()) return !archived;
        return !adapter.repository().filter(state,Collections.singletonList(row),archived).isEmpty();
    }

    public void bind(InboxProjectionBinding binding, PremiumInboxState state) {
        sync.bind(state);
        archive.setSelected(archived);
        classified.setSelected(workOnly);
        archive.setAlpha(archived ? 1f : .7f);
        classified.setAlpha(workOnly ? 1f : .7f);
        if (!ready()) return;
        binding.onHold(row -> {
            if (!includes(state,row)) return;
            long ticket = generation;
            boolean target = !archived;
            int label = target ? R.string.v4_archive : R.string.v4_unarchive;
            dialog = new AlertDialog.Builder(context).setTitle(label)
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(label,(d,which) -> {
                        if (generation == ticket && includes(state,row))
                            adapter.repository().archive(state,row,target);
                    }).show();
        });
    }

    private void requests() {
        if (!ready()) { unavailable(); return; }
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
    }
}
