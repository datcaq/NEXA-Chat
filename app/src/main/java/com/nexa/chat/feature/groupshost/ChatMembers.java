package com.nexa.chat.feature.groupshost;

import android.widget.LinearLayout;
import android.widget.TextView;
import com.nexa.chat.R;
import com.nexa.chat.feature.groups.GroupsIntegration;
import com.nexa.chat.feature.groups.model.GroupModels.*;
import com.nexa.chat.feature.groups.repository.GroupRepository.Result;
import com.nexa.chat.ui.ConversationScreen;
import java.util.*;
import java.util.function.*;

/** A membership-period-local intersection of active members and visible directory people. */
final class ChatMembers {
    private final ConversationScreen screen;
    private final GroupsIntegration.Dependencies deps;
    private final BooleanSupplier live;
    private final String group;
    private final Runnable manage;
    private final Map<String,String> names = new HashMap<>();
    private final Map<String,String> roles = new LinkedHashMap<>();
    private final Map<TextView,String> labels = new IdentityHashMap<>();
    private LinearLayout roster;
    private boolean closed, failed, loaded;
    private long generation;
    private final String selfName;

    ChatMembers(ConversationScreen screen, String group, String self, BooleanSupplier live, Runnable manage) {
        this.screen = screen;
        this.manage = manage;
        this.group = group;
        this.live = live;
        deps = GroupsIntegration.get();
        selfName = self;
    }

    boolean active() { return !closed && deps == GroupsIntegration.get() && live.getAsBoolean(); }

    void close() {
        closed = true;
        names.clear();
        roles.clear();
        labels.clear();
        roster = null;
    }

    void start() {
        if (!active()) return;
        screen.bind(this::active, list -> {
            roster = new LinearLayout(list.getContext());
            roster.setOrientation(LinearLayout.VERTICAL);
            list.addView(roster);
            reload();
        });
        reload();
    }

    private void reload() {
        if (!active()) return;
        generation++;
        failed = loaded = false;
        names.clear();
        roles.clear();
        if (selfName != null && !selfName.trim().isEmpty())
            names.put(deps.scope.userId().toString(), selfName);
        refresh();
        deps.groups.details(group, result(summary -> {
            if (summary.conversation != null && group.equals(summary.conversation.id) && summary.memberCount > 0)
                screen.identity(summary.conversation.title, summary.memberCount);
        }, false));
        members(0);
        friends(0);
    }

    private <T> Result<T> result(Consumer<T> accept, boolean required) {
        long ticket = generation;
        return new Result<T>() {
            public void success(T value) {
                screen.post(() -> {
                    if (ticket != generation || !active()) return;
                    if (value != null) accept.accept(value);
                    else if (required) failed = true;
                    refresh();
                });
            }
            public void failure(String code) {
                screen.post(() -> {
                    if (ticket != generation || !active()) return;
                    if (required) { failed = true; roles.clear(); }
                    refresh();
                });
            }
        };
    }

    private void members(int page) {
        deps.groups.members(group,page,result(data -> {
            if (data.page != page || data.items == null) { failed = true; return; }
            for (Member m : data.items) if (m != null && "ACTIVE".equals(m.status) && m.userId != null)
                roles.put(m.userId,m.role);
            if (data.hasNext && page < 99) members(page+1);
            else if (!data.hasNext && roles.containsKey(deps.scope.userId().toString())) loaded = true;
            else failed = true;
        },true));
    }

    private void friends(int page) {
        deps.people.friends(page,result(data -> {
            if (data.page != page || data.items == null) return;
            for (Person p : data.items) if (p != null && p.eligible && p.displayName != null
                    && !p.displayName.trim().isEmpty() && !p.displayName.equals(p.id))
                names.put(p.id,p.displayName);
            if (data.hasNext && page < 99) friends(page+1);
        },false));
    }

    void newRows() { labels.clear(); }

    void label(TextView label, String id) {
        labels.put(label,id);
        apply(label,id);
    }

    private void apply(TextView v,String id) {
        boolean known = loaded && !failed && roles.containsKey(id);
        String name = known ? names.get(id) : null;
        v.setText(name == null ? v.getContext().getString(R.string.projection_user) : name);
        v.setEnabled(known);
    }

    void profile(String id) {
        if (!active() || !loaded || failed || !roles.containsKey(id)) return;
        var page = screen.destination(R.string.chat_profile,true);
        screen.hero(page,names.getOrDefault(id,page.getContext().getString(R.string.projection_user)),false);
        screen.line(page,page.getContext().getString(role(id)),null).setGravity(android.view.Gravity.CENTER);
    }

    private int role(String id) {
        return "OWNER".equals(roles.get(id)) ? R.string.chat_owner : R.string.chat_member;
    }

    private void refresh() {
        labels.forEach(this::apply);
        if (roster == null || !roster.isAttachedToWindow()) return;
        roster.removeAllViews();
        var ctx = roster.getContext();
        screen.line(roster,ctx.getText(failed ? R.string.group_host_denied :
                loaded ? R.string.chat_members : R.string.chat_loading),null);
        if (!loaded || failed) return;
        if (deps.groups.lifecycleSession() != null)
            screen.line(roster, ctx.getText(R.string.groups_detail), () -> {
                if (active() && loaded && !failed) manage.run();
            });
        for (String id : roles.keySet()) {
            String label = names.getOrDefault(id,ctx.getString(R.string.projection_user));
            var row = screen.line(roster,label + "   ·   " + ctx.getString(role(id)),() -> profile(id));
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.nx_person,0,0,0);
            row.setCompoundDrawablePadding(16);
        }
    }
}
