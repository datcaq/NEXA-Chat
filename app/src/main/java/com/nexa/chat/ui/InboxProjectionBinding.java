package com.nexa.chat.ui;

import android.os.Looper;
import android.widget.LinearLayout;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Filter;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Summary;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Main-thread presentation only. Mounted only for complete authorized snapshots.
 * The owner must serialize admission, updates and retirement with this binding.
 * No subscription or grant is established here. Use a fresh instance per scope.
 */
public final class InboxProjectionBinding implements AutoCloseable {
    private final LinearLayout list;
    private final Scope expected;
    private final PremiumInboxState state;
    private final Supplier<Scope> current;
    private final BiPredicate<Scope, PremiumInboxState> owns;
    private final Predicate<Summary> authorized;
    private final Consumer<UUID> open;
    private Consumer<Summary> hold;
    private com.nexa.chat.feature.messaging.v4.ProjectionHost images;
    private final java.util.List<com.nexa.chat.feature.messaging.v4.PrivateProjection> slots =
            new java.util.ArrayList<>();
    public void bindImages(com.nexa.chat.feature.messaging.v4.ProjectionHost images) {
        this.images = images;
    }

    private int holdLabel;
    private Predicate<Summary> confirmedWork;
    private java.util.function.BiConsumer<Summary,Boolean> changeWork;

    public void onHold(int label, Consumer<Summary> action) {
        holdLabel = label;
        hold = action;
    }

    public void bindConfirmedWork(Predicate<Summary> confirmed,
                                  java.util.function.BiConsumer<Summary,Boolean> submit) {
        confirmedWork = confirmed;
        changeWork = submit;
    }
    private long generation;
    private Runnable reapply;
    private java.util.Set<String> work;

    public void bindWork(java.util.Set<String> labels, Runnable filter) {
        reapply = filter;
        work = labels;
    }
    private boolean closed;

    public InboxProjectionBinding(LinearLayout list, Scope expected, PremiumInboxState state,
            Supplier<Scope> current, BiPredicate<Scope, PremiumInboxState> owns,
            Predicate<Summary> authorized, Consumer<UUID> open) {
        checkThread();
        if (list.getChildCount() != 0) throw new IllegalArgumentException("Dedicated empty container required");
        this.list = list;
        this.expected = Objects.requireNonNull(expected);
        this.state = Objects.requireNonNull(state);
        this.current = Objects.requireNonNull(current);
        // The reducer does not expose its own scope. Never trust a caller-supplied UUID alone.
        this.owns = Objects.requireNonNull(owns);
        // Owner verifies current conversation, type, grant/period and visibility revision.
        this.authorized = Objects.requireNonNull(authorized);
        this.open = Objects.requireNonNull(open);
        list.addOnAttachStateChangeListener(detach);
        list.setSaveEnabled(false);
        list.setSaveFromParentEnabled(false);
    }

    private final android.view.View.OnAttachStateChangeListener detach =
            new android.view.View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(android.view.View view) {}
                @Override public void onViewDetachedFromWindow(android.view.View view) { close(); }
            };

    private static void checkThread() {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("UI thread required");
    }

    private boolean live() {
        return !closed && expected.equals(current.get()) && owns.test(expected, state) && state.valid();
    }

    /** A queued callback carries a ticket, never a snapshot or preview. */
    public Runnable prepare(Filter filter) {
        checkThread();
        Objects.requireNonNull(filter);
        long ticket = ++generation;
        return () -> {
            checkThread();
            if (closed || ticket != generation) return;
            redraw(filter, ticket);
        };
    }

    private void redraw(Filter filter, long ticket) {
        clear();
        if (!live()) return;
        String revision = state.snapshotRevision();
        if (revision == null) return;
        var clock = Clock.systemDefaultZone();
        for (Summary row : state.rows(filter)) {
            if (!live() || generation != ticket || !revision.equals(state.snapshotRevision())) {
                clear();
                return;
            }
            if (!authorized.test(row)) continue;
            var button = new InboxRow(list.getContext());
            bind(button, row, clock, ticket, revision);
            list.addView(button);
        }
        if (!live() || ticket != generation || !revision.equals(state.snapshotRevision())) clear();
    }

    private boolean currentRow(long ticket, String revision, Summary row) {
        if (ticket != generation || !live() || !revision.equals(state.snapshotRevision())) return false;
        return authorized.test(row);
    }

    private void bind(InboxRow button, Summary row, Clock clock, long ticket, String revision) {
        var context = button.getContext();
        boolean group = row.type() == Type.GROUP;
        String title = row.title();
        if (title == null || title.trim().isEmpty()) {
            title = context.getString(group ? R.string.projection_group : R.string.projection_user);
        }
        var avatar = context.getDrawable(group ? R.drawable.nx_group_fallback : R.drawable.nx_person);
        avatar.setBounds(0, 0, avatar.getIntrinsicWidth(), avatar.getIntrinsicHeight());
        String stamp = InboxFormat.timestamp(row.visibleUpdatedAt().toString(), clock,
                context.getResources().getConfiguration().getLocales().get(0),
                context.getString(R.string.inbox_yesterday));
        String line = null;
        int icon = 0;
        var preview = row.lastVisibleMessage();
        if (preview != null) {
            String body = null;
            switch (preview.kind()) {
                case "TEXT": body = preview.excerpt(); break;
                case "IMAGE": body = context.getString(R.string.inbox_photo); icon = R.drawable.nx_photo; break;
                case "VIDEO": body = context.getString(R.string.inbox_video); icon = R.drawable.nx_video; break;
                case "FILE": body = context.getString(R.string.projection_file); icon = R.drawable.nx_pdf; break;
                case "VOICE": body = context.getString(R.string.media_voice_message); icon = R.drawable.nx_voice; break;
                case "LOCATION": body = context.getString(R.string.media_location); icon = R.drawable.nx_location; break;
                default: break;
            }
            line = InboxLabels.preview(body, preview.own(), context.getString(R.string.inbox_own),
                    group ? preview.senderDisplayName() : null);
        }
        UUID id = row.conversationId();
        // bind() retires old listeners before installing the current row.
        button.bind(() -> currentRow(ticket, revision, row), title, stamp, line, row.unreadCount(),
                avatar, icon, () -> {
                    // Reject an old click even if a replacement snapshot reused its revision.
                    if (currentRow(ticket, revision, row) && state.rows(Filter.ALL).contains(row)) open.accept(id);
                    else button.retire();
                });
        if (!group && images != null && row.avatarRef() != null && com.nexa.chat.BuildConfig.STAGE_PEER_AVATAR) {
            var end = button.getCompoundDrawablesRelative()[2];
            slots.add(images.image(row.avatarRef(),
                    () -> currentRow(ticket,revision,row) && state.rows(Filter.ALL).contains(row),
                    () -> button.setCompoundDrawablesRelative(avatar,null,end,null), image -> {
                if (!currentRow(ticket, revision, row) || !button.isAttachedToWindow()) return;
                var photo = androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(
                        context.getResources(), image);
                photo.setCircular(true);
                photo.setBounds(avatar.getBounds());
                button.setCompoundDrawablesRelative(photo,null,end,null);
            }));
        }
        if (reapply != null || confirmedWork != null || hold != null) {
            String key = QuickData.workKey(expected.account(), id,
                    group ? row.membershipPeriod() : row.directAuthorityId());
            boolean hasWork = reapply != null || confirmedWork != null;
            boolean marked = confirmedWork != null ? confirmedWork.test(row) : work != null && work.contains(key);
            button.setTag(R.id.quick_work_mark, marked);
            button.setOnLongClickListener(v -> {
                if (!currentRow(ticket, revision, row) || !button.isShown()) return true;
                boolean selected = confirmedWork != null ? confirmedWork.test(row) : work != null && work.contains(key);
                android.widget.PopupMenu menu = new android.widget.PopupMenu(context, button);
                if (hasWork) menu.getMenu().add(0, R.id.quick_work_mark, 0,
                        selected ? R.string.quick_remove : R.string.quick_move);
                if (hold != null) menu.getMenu().add(0, holdLabel, 1, holdLabel);
                menu.setOnMenuItemClickListener(action -> {
                    if (!currentRow(ticket, revision, row) || !button.isShown()
                            || !state.rows(Filter.ALL).contains(row)) return true;
                    if (action.getItemId() == holdLabel && hold != null) {
                        hold.accept(row);
                        return true;
                    }
                    if (action.getItemId() != R.id.quick_work_mark || !hasWork) return true;
                    if (changeWork != null) {
                        if (confirmedWork.test(row) == selected) changeWork.accept(row, !selected);
                        return true;
                    }
                    if (work.contains(key) != selected) return true;
                    if (selected) work.remove(key); else work.add(key);
                    button.setTag(R.id.quick_work_mark, !selected);
                    reapply.run();
                    com.google.android.material.snackbar.Snackbar.make(list,
                            selected ? R.string.quick_removed : R.string.quick_added,
                            com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
                            .setAction(R.string.quick_undo, undo -> {
                                if (!currentRow(ticket, revision, row) || work.contains(key) == selected
                                        || !state.rows(Filter.ALL).contains(row)) return;
                                if (selected) work.add(key); else work.remove(key);
                                button.setTag(R.id.quick_work_mark, selected);
                                reapply.run();
                            }).show();
                    return true;
                });
                menu.show();
                return true;
            });
        }
    }

    private void clear() {
        for (var slot : slots) slot.close();
        slots.clear();
        for (int i = 0; i < list.getChildCount(); i++) ((InboxRow) list.getChildAt(i)).retire();
        list.removeAllViews();
    }

    /** Owner calls synchronously on invalidation, before recycling the container. */
    @Override public void close() {
        images = null;
        hold = null;
        checkThread();
        if (closed) return;
        closed = true;
        list.removeOnAttachStateChangeListener(detach);
        generation++;
        clear();
    }
}
