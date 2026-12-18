package com.nexa.chat.feature.calling;

import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import java.util.*;
import java.util.function.Supplier;

/** Local authority is never taken from a remote frame. Identity comparison fences reconnects. */
public final class CallAdmission {
    public final ChatAdmission chat;
    public final UUID id, caller;
    public final Set<UUID> participants;
    public final boolean video, trickle;
    private final Supplier<ChatAdmission> current;

    public CallAdmission(ChatAdmission chat, Supplier<ChatAdmission> current, UUID id,
                         UUID caller, Set<UUID> members, boolean video, boolean trickle) {
        this.chat = Objects.requireNonNull(chat);
        this.current = Objects.requireNonNull(current);
        this.id = Objects.requireNonNull(id);
        this.caller = Objects.requireNonNull(caller);
        Set<UUID> copy = new LinkedHashSet<>(members);
        if (copy.contains(null) || !copy.contains(caller) || !copy.contains(chat.session.account())
                || copy.size() < 2 || (direct() && copy.size() != 2)) throw new IllegalArgumentException();
        this.participants = Collections.unmodifiableSet(copy);
        this.video = video;
        this.trickle = trickle;
    }

    public boolean direct() {
        return chat.type == com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type.DIRECT;
    }
    public boolean outgoing() { return caller.equals(chat.session.account()); }
    public boolean valid() { return current.get() == chat; }
}
