package com.nexa.chat.feature.messaging.inbox;

import java.util.UUID;
import java.util.concurrent.Executor;
import okhttp3.*;

public final class ReceiptFixture {
    private ReceiptFixture() {}
    public static ReadCursorClient open(OkHttpClient http, HttpUrl origin, PremiumInboxState.Scope scope,
            String inbox, String capabilities, UUID room, Executor owner) throws Exception {
        var caps = PremiumInboxWire.capabilities(capabilities);
        if (!caps.receipt) throw new AssertionError("Receipt capability absent");
        for (var item : PremiumInboxWire.page(inbox).rows) {
            if (room.equals(item.conversationId()))
                return new ReadCursorClient(http, origin, scope, () -> scope, item, caps, owner);
        }
        throw new AssertionError("Missing DIRECT");
    }
}
