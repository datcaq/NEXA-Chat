package com.nexa.chat.feature.messaging.inbox;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.advanced.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import okhttp3.*;

/** One authenticated admission. Only already displayed messages may be reconciled. */
final class ServingReactions implements AutoCloseable {
    final MessageActions actions;
    private final ChatAdmission scope;
    private final Call.Factory http;
    private final HttpUrl origin;
    private final Executor owner;
    private final Runnable denied;
    private final Map<UUID,Call> calls = new HashMap<>();
    private final Set<UUID> refreshAgain = new HashSet<>();
    private final LinkedHashSet<UUID> displayed = new LinkedHashSet<>();
    private boolean connected, closed;

    ServingReactions(Call.Factory http, HttpUrl origin, Executor owner, ChatAdmission scope,
            Supplier<ChatAdmission> current, Runnable denied) {
        this(http,origin,owner,scope,current,denied,null);
    }

    ServingReactions(Call.Factory http, HttpUrl origin, Executor owner, ChatAdmission scope,
            Supplier<ChatAdmission> current, Runnable denied, MessageActions.Replies replies) {
        this.http = http;
        this.origin = origin;
        this.owner = owner;
        this.scope = scope;
        this.denied = denied;
        actions = new MessageActions(scope, current, replies,
                (s,op,id,emoji,revision) -> s == scope && send(id,op,emoji,revision), ServingReactionWire.EMOJI);
    }

    void connected() { connected = true; refresh(); }

    void visible(UUID id) {
        if (closed || !actions.contains(id)) return;
        if (displayed.add(id) && connected) send(id,null,null,0);
    }

    void refresh() {
        if (!connected || closed) return;
        for (UUID id : new ArrayList<>(displayed)) {
            if (!actions.contains(id)) displayed.remove(id);
            else if (calls.containsKey(id)) refreshAgain.add(id);
            else send(id,null,null,0);
        }
    }

    private boolean send(UUID id, UUID op, String emoji, long revision) {
        if (closed || !connected || !actions.contains(id) || !displayed.contains(id)
                || calls.containsKey(id)) return false;
        try {
            Request request = ServingReactionWire.request(origin, scope, id, op, Long.toString(revision), emoji);
            Call call = http.newCall(request);
            calls.put(id,call);
            call.enqueue(new Callback() {
                @Override public void onFailure(Call c, IOException error) {
                    owner.execute(() -> finish(c,id,op,0,null));
                }
                @Override public void onResponse(Call c, Response response) {
                    try (Response r = response) {
                        int status = r.code();
                        String raw = status == 200 && r.body()!=null ? r.peekBody(8192).string() : null;
                        owner.execute(() -> finish(c,id,op,status,raw));
                    } catch (IOException failure) { onFailure(c,failure); }
                }
            });
            return true;
        } catch (RuntimeException unavailable) { calls.remove(id); return false; }
    }

    private void finish(Call call, UUID id, UUID op, int code, String raw) {
        if (closed || !calls.remove(id,call) || !actions.contains(id)) return;
        if (code == 401 || code == 404) { denied.run(); return; }
        boolean applied = false;
        if (raw != null) try {
            var json = JsonParser.parseString(raw).getAsJsonObject();
            boolean group = scope.type == PremiumInboxState.Type.GROUP;
            var update = ServingReactionWire.decode(actions.reactions, group, id, json);
            applied = actions.reactions.refresh(scope,update);
        } catch (RuntimeException malformed) { /* Never infer success. */ }
        if (op != null && !applied) actions.reactions.rejected(scope,id,op);
        if (refreshAgain.remove(id) || op != null && !applied) send(id,null,null,0);
    }

    void disconnected() {
        connected = false;
        for (Call call : calls.values()) call.cancel();
        calls.clear();
        displayed.clear();
        refreshAgain.clear();
    }

    @Override public void close() {
        closed = true;
        disconnected();
        actions.close();
    }
}
