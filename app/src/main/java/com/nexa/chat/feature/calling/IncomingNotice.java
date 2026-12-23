package com.nexa.chat.feature.calling;

import com.google.gson.JsonObject;
import java.time.OffsetDateTime;
import java.util.UUID;
import static com.nexa.chat.feature.calling.CandidateCalls.*;

/** Pre-subscription metadata only. Never grants access to a room or to media. */
public final class IncomingNotice {
    public final UUID call, event, sender, conversation, authority, generation;
    public final boolean cancel, video;
    final long expires;

    public IncomingNotice(JsonObject o) {
        if (o.size()!=12 || !"call.incoming".equals(text(o,"type"))) throw new IllegalArgumentException();
        call=uuid(o,"callId");
        event=uuid(o,"eventId");
        sender=uuid(o,"sender");
        conversation=uuid(o,"conversationId");
        authority=uuid(o,"authorityId");
        generation=uuid(o,"connectionGeneration");
        uuid(o,"operationId");
        String mode=text(o,"mode"), kind=text(o,"kind");
        if (!mode.matches("VOICE|VIDEO") || !kind.matches("INVITE|CANCEL"))
            throw new IllegalArgumentException();
        video=mode.equals("VIDEO");
        cancel=kind.equals("CANCEL");
        if (!(cancel ? "2" : "1").equals(o.get("revision").toString())) throw new IllegalArgumentException();
        expires=OffsetDateTime.parse(text(o,"expiresAt")).toInstant().toEpochMilli();
    }

    boolean scoped(UUID gen, UUID peer, UUID room, UUID grant) {
        return generation.equals(gen) && sender.equals(peer) && conversation.equals(room) && authority.equals(grant);
    }

    public long remaining(long upper) {
        return upper > 0 && expires > upper ? Math.min(CallChannel.RING_MS, expires-upper) : 0;
    }
}
