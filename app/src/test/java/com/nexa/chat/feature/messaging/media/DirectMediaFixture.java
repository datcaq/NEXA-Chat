package com.nexa.chat.feature.messaging.media;

import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;

/** Package bridge for a local JVM transfer and picker, with no production host installed. */
public final class DirectMediaFixture {
    public final MediaTransferClient client;
    private final LocalAttachmentSelection<String> selection;

    public DirectMediaFixture(HttpUrl url, Path cache, BooleanSupplier current, java.util.UUID user, java.util.UUID epoch) {
        client = new MediaTransferClient(url, new OkHttpClient(), cache, () -> true, user, epoch);
        selection = new LocalAttachmentSelection<>(current);
    }

    public long pick() { return selection.begin(); }
    public boolean finish(long ticket) { return selection.finish(ticket, "private preview"); }
    public String preview() { return selection.selected(); }
    public void detach() { selection.close(); }
}
