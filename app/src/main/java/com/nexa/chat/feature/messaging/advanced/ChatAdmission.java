package com.nexa.chat.feature.messaging.advanced;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type;
import java.util.Objects;
import java.util.UUID;

/** One admission, including the connection lifetime. Reconnect creates a different instance. */
public final class ChatAdmission {
    public final Scope session;
    public final Type type;
    public final UUID conversation, lineage;
    public final long visibility;

    public ChatAdmission(Scope session, Type type, UUID conversation, UUID lineage, long visibility) {
        this.session = Objects.requireNonNull(session);
        this.type = Objects.requireNonNull(type);
        this.conversation = Objects.requireNonNull(conversation);
        this.lineage = Objects.requireNonNull(lineage);
        if (visibility < 0) throw new IllegalArgumentException();
        this.visibility = visibility;
    }
}
