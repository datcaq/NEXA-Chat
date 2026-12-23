package com.nexa.chat.feature.messaging.inbox;

import java.util.UUID;
import okhttp3.HttpUrl;
import static com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;

public final class HostReaderFixture {
    public static ReadCursorClient group(UUID account, UUID epoch, UUID session, UUID room, UUID period)
            throws Exception {
        Scope scope = new Scope(account, epoch, session);
        Summary row = new Summary(room, Type.GROUP, null, null, java.time.Instant.EPOCH,
                "1", "3", null, period, null, null, null);
        return new ReadCursorClient(request -> { throw new AssertionError(); },
                HttpUrl.get("https://example.invalid"), scope, () -> scope, row,
                ReadCursorClientTest.caps(true, false), Runnable::run);
    }
}
