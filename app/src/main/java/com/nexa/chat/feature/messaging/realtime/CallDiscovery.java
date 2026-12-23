package com.nexa.chat.feature.messaging.realtime;

import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxWire;
import java.io.IOException;
import okhttp3.*;

/** Per-OPEN discovery on the session-bound client, including reconnects. */
final class CallDiscovery {
    private static String get(OkHttpClient http, HttpUrl url) throws IOException {
        try (var response = http.newCall(new Request.Builder().url(url).build()).execute()) {
            if (response.code() != 200 || response.body() == null) throw new IOException("Discovery denied");
            return response.body().string();
        }
    }

    static ChatAdmission resolve(OkHttpClient http, HttpUrl origin, DirectAdmissionHttp opened,
                                 PremiumInboxState.Scope session) throws IOException {
        var caps = PremiumInboxWire.capabilities(get(http, origin.resolve("/api/v1/capabilities")));
        if (!caps.premiumWss) return null;
        var inbox = origin.resolve("/api/v1/inbox");
        var url = inbox;
        for (int i = 0; i < 10; i++) {
            var page = PremiumInboxWire.page(get(http, url), caps);
            for (var row : page.rows) {
                if (!opened.id.equals(row.conversationId())) continue;
                if (row.type() != PremiumInboxState.Type.DIRECT || !opened.authority.equals(row.directAuthorityId()))
                    return null;
                return new ChatAdmission(session, row.type(), opened.id, opened.authority,
                        Long.parseLong(row.visibilityRevision()));
            }
            if (page.nextCursor == null) break;
            url = inbox.newBuilder().addQueryParameter("cursor", page.nextCursor).build();
        }
        return null;
    }
}
