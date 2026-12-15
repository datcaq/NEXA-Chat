package com.nexa.chat.feature.messaging.realtime;

import com.google.gson.JsonObject;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import okhttp3.HttpUrl;
import okhttp3.Request;

/** Inactive adapter. Only an owner-verified session may supply the scoped transport. */
final class GroupAuthorityResolver implements GroupHostAdapter.Resolver {
    interface Transport {
        // The transport owns bearer injection, redirects disabled and bounded JSON decoding.
        Runnable execute(Request request, Consumer<Reply> complete);
    }

    // Installed only behind the GROUP approval gate. The supplied client must already be bound to the
    // verified account/epoch by Auth. This adapter never receives a raw bearer.
    static Transport scoped(okhttp3.OkHttpClient authenticated) {
        var client = authenticated.newBuilder().followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).cache(null).build();
        return (request, complete) -> {
            int limit = request.url().encodedPath().endsWith("/messages") ? 2097152 : 16384;
            var call = client.newCall(request);
            call.enqueue(new okhttp3.Callback() {
                @Override public void onFailure(okhttp3.Call ignored, java.io.IOException failure) {
                    complete.accept(null);
                }

                @Override public void onResponse(okhttp3.Call ignored, okhttp3.Response response) {
                    Reply result = null;
                    try (okhttp3.Response closed = response) {
                        if ((response.code() == 200 || response.code() == 201) && response.cacheControl().noStore()
                                && response.body() != null) {
                            var source = response.body().source();
                            if (!source.request(limit + 1L)) {
                                var json = com.google.gson.JsonParser.parseString(source.readUtf8());
                                result = new Reply(response.code(), json.getAsJsonObject());
                            }
                        } else if (!response.isSuccessful()) {
                            result = new Reply(response.code(), null);
                        }
                    } catch (java.io.IOException | RuntimeException malformed) {
                        result = null;
                    }
                    complete.accept(result);
                }
            });
            return call::cancel;
        };
    }

    static final class Reply {
        final int status;
        final JsonObject body;
        Reply(int status, JsonObject body) {
            this.status = status;
            this.body = body;
        }
    }

    Runnable read(UUID group, Consumer<GroupCandidateWire> complete) {
        var request = new Request.Builder().url(GroupChatWire.groupPath(origin, group)
                .addPathSegment("membership-authority").build()).header("Cache-Control", "no-store").build();
        return transport.execute(request, reply -> {
            GroupCandidateWire snapshot = null;
            if (reply != null && reply.status == 200) {
                try { snapshot = new GroupCandidateWire(group, owner.userId(), serverSession, reply.body); }
                catch (RuntimeException invalid) { /* deny */ }
            }
            GroupCandidateWire result = snapshot;
            ui.execute(() -> complete.accept(result));
        });
    }

    private final GroupsAccountScope owner;
    private final UUID serverSession;
    private final HttpUrl origin;
    private final Transport transport;
    private final Executor ui;
    private final Consumer<GroupCandidateWire> inspected;

    GroupAuthorityResolver(GroupsAccountScope owner, UUID serverSession, HttpUrl origin,
                           Transport transport, Executor ui, Consumer<GroupCandidateWire> inspected) {
        this.owner = owner;
        this.serverSession = java.util.Objects.requireNonNull(serverSession);
        this.origin = origin;
        this.transport = transport;
        this.ui = ui;
        this.inspected = inspected;
    }

    @Override public void resolve(GroupsAccountScope account, UUID group, GroupHostAdapter.Reason reason,
                                  GroupHostAdapter.Request request) {
        if (owner != account || !account.hasAccess()) {
            request.deny();
            return;
        }
        request.onCancel(read(group, result -> request.dispatch(Runnable::run, current -> {
            try {
                if (result != null) inspected.accept(result);
            } finally {
                // Inspection alone cannot authorize a conversation.
                current.deny();
            }
        })));
    }
}
