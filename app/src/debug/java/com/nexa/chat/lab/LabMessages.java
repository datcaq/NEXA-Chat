package com.nexa.chat.lab;

import static com.nexa.chat.lab.LabTransport.*;
import com.google.gson.*;
import com.nexa.chat.feature.messaging.advanced.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntConsumer;

/** Install actions in the existing chat decorations. All projection changes run on the UI executor. */
public final class LabMessages implements MessageActions.Replies, ReactionRepository.Port, AutoCloseable {
    private static final List<String> EMOJI = Arrays.asList("❤️", "😆", "😮", "😢", "😡", "👍");
    public final MessageActions actions;
    private final LabTransport lab;
    private final Executor ui;
    private final IntConsumer failure;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean closed;
    Runnable onReply = () -> {};

    public LabMessages(LabTransport lab, Executor ui, IntConsumer failure) {
        this.lab = lab;
        this.ui = ui;
        this.failure = failure;
        actions = new MessageActions(lab.scope, () -> lab.current() ? lab.scope : null, this, this, EMOJI);
        lab.onClose(() -> ui.execute(this::close));
    }

    private void post(Runnable task) {
        ui.execute(() -> {
            if (!closed && actions.current()) task.run();
        });
    }

    private void failed(Exception ex, Runnable rollback) {
        int status = ex instanceof Failure ? ((Failure) ex).status : 0;
        post(() -> {
            rollback.run();
            failure.accept(status);
        });
    }

    @Override public boolean submit(MessageActions.Pending request) {
        if (closed || request.scope != lab.scope || !lab.current()) return false;
        worker.execute(() -> {
            if (closed) return;
            JsonObject body = new JsonObject();
            body.addProperty("clientMessageId", request.clientMessageId.toString());
            body.addProperty("replyToMessageId", request.replyToMessageId.toString());
            body.addProperty("body", request.body);
            try {
                JsonObject response = lab.object(lab.route("reply").post(json(body)));
                fields(response, "messageId", "clientMessageId", "replyToMessageId");
                UUID message = id(response, "messageId");
                UUID target = target(response);
                require(request.clientMessageId.equals(id(response, "clientMessageId"))
                        && !message.equals(request.replyToMessageId)
                        && (target == null || target.equals(request.replyToMessageId)));
                post(() -> {
                    actions.replyResult(request, message, target);
                    onReply.run();
                });
            } catch (IOException | RuntimeException ex) {
                failed(ex, () -> {
                    if (ex instanceof Failure && ((Failure) ex).status < 500) {
                        if (((Failure) ex).status == 404) actions.hide(lab.scope, request.replyToMessageId);
                        actions.replyResult(request, null, null);
                    }
                });
            }
        });
        return true;
    }

    private static UUID target(JsonObject response) {
        return response.get("replyToMessageId").isJsonNull() ? null : id(response, "replyToMessageId");
    }

    @Override public boolean requiresLookup() { return true; }

    @Override public void published(MessageActions.Row row) {
        if (closed || row.scope != lab.scope) return;
        worker.execute(() -> {
            try {
                JsonObject response = lab.object(lab.route("history/" + row.messageId + "/reply"));
                fields(response, "replyToMessageId");
                UUID target = target(response);
                post(() -> actions.authorizeQuote(row, target));
            } catch (IOException | RuntimeException ex) {
                failed(ex, () -> actions.authorizeQuote(row, null));
                if (ex instanceof Failure && ((Failure) ex).status == 404) {
                    post(() -> actions.hide(lab.scope, row.messageId));
                    return;
                }
            }
            refresh(row.messageId);
        });
    }

    void reload() {
        if (!closed) actions.reload();
    }

    private void refresh(UUID message) {
        try {
            var update = parse(message, lab.object(lab.projection(message, "reactions", "reactions/" + message)));
            post(() -> actions.reactions.refresh(lab.scope, update));
        } catch (IOException | RuntimeException ex) {
            failed(ex, () -> {
                if (ex instanceof Failure && ((Failure) ex).status == 404) actions.hide(lab.scope, message);
            });
        }
    }

    ReactionRepository.Aggregate parse(UUID message, JsonObject obj) {
        fields(obj, "messageId", "revision", "mine", "scope", "counts");
        boolean group = lab.scope.type == Type.GROUP;
        require(message.equals(id(obj, "messageId"))
                && (group ? "SELF_ONLY" : "DIRECT_VISIBLE").equals(string(obj, "scope")));
        String mine = obj.get("mine").isJsonNull() ? null : string(obj, "mine");
        JsonObject counts = obj.getAsJsonObject("counts");
        Map<String, String> values = new LinkedHashMap<>();
        for (var entry : counts.entrySet()) values.put(entry.getKey(), string(counts, entry.getKey()));
        if (group) require(mine == null ? values.isEmpty()
                : values.size() == 1 && "1".equals(values.get(mine)));
        return actions.reactions.decode(message, string(obj, "revision"), values, mine);
    }

    @Override public boolean change(ChatAdmission scope, UUID op, UUID message, String emoji, long revision) {
        if (closed || scope != lab.scope || !lab.current() || revision < 0
                || emoji != null && !EMOJI.contains(emoji)) return false;
        worker.execute(() -> {
            JsonObject body = new JsonObject();
            body.addProperty("operationId", op.toString());
            body.addProperty("expectedRevision", Long.toString(revision));
            body.addProperty("emoji", emoji);
            try {
                var result = parse(message, lab.object(lab.projection(message, "reactions", "reactions/" + message).put(json(body))));
                require(result.revision > revision);
                post(() -> actions.reactions.merge(scope, op, result));
            } catch (IOException | RuntimeException ex) {
                failed(ex, () -> actions.reactions.rejected(scope, message, op));
                refresh(message);
            }
        });
        return true;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        worker.shutdownNow();
        actions.close();
        lab.close();
    }
}
