package com.nexa.chat.feature.messaging.realtime;

import com.nexa.chat.feature.messaging.media.MediaTransferClient;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** One dialog and admission. Never bind an old picker or retry to another screen. */
final class DirectMediaComposer implements AutoCloseable {
    interface Upload {
        boolean start(MediaTransferClient client, List<MediaTransferClient.Upload> files, Executor worker,
                      Consumer<DirectMediaRest> ready, Consumer<IOException> failure);
    }
    interface Send {
        boolean start(DirectMediaRest op, MediaTransferClient client, Executor worker,
                      Consumer<DirectMediaRest.Outcome> result);
    }
    private final DirectChatScope.Admission admission;
    final MediaTransferClient client;
    private final Executor worker, ui;
    private final Upload upload;
    private final Send send;
    private DirectMediaRest retry;
    private boolean busy;
    private volatile boolean closed;

    DirectMediaComposer(DirectChatScope.Admission admission, MediaTransferClient client, Executor worker,
                        Executor ui, Upload upload, Send send) {
        this.admission = admission;
        this.client = client;
        this.worker = worker;
        this.ui = ui;
        this.upload = upload;
        this.send = send;
    }

    boolean current() { return !closed && admission.owns(client); }
    boolean canRetry() { return current() && retry != null && !busy; }

    boolean submit(MediaTransferClient.Source source, Consumer<DirectMediaRest.Outcome> result) {
        if (!current() || busy || (source == null) != (retry != null)) return false;
        busy = true;
        if (retry != null) {
            commit(result);
            return true;
        }
        worker.execute(() -> {
            if (closed) return;
            try {
                var file = source.prepare(client);
                ui.execute(() -> {
                    if (!current()) { file.close(); return; }
                    if (!upload.start(client, Collections.singletonList(file), worker, op -> {
                        file.close();
                        if (!current()) return;
                        retry = op;
                        commit(result);
                    }, error -> {
                        file.close();
                        fail(result);
                    })) {
                        file.close();
                        fail(result);
                    }
                });
            } catch (IOException | RuntimeException invalid) {
                ui.execute(() -> fail(result));
            }
        });
        return true;
    }

    private void commit(Consumer<DirectMediaRest.Outcome> result) {
        if (!send.start(retry, client, worker, outcome -> {
            if (!current()) return;
            busy = false;
            if (outcome != DirectMediaRest.Outcome.UNCERTAIN) retry = null;
            result.accept(outcome);
        })) fail(result);
    }

    private void fail(Consumer<DirectMediaRest.Outcome> result) {
        busy = false;
        retry = null;
        if (current()) result.accept(DirectMediaRest.Outcome.DENIED);
    }

    @Override public void close() { closed = true; retry = null; }
}
