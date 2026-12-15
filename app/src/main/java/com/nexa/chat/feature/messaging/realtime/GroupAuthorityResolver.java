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
        Runnable get(Request request, Consumer<Reply> complete);
    }

    // No production installation. The supplied client must already be bound to the
    // verified account/epoch by Auth. This adapter never receives a raw bearer.
    static Transport scoped(okhttp3.OkHttpClient authenticated) {
        var client = authenticated.newBuilder().followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).cache(null).build();
        return (request, complete) -> {
            var call = client.newCall(request);
            call.enqueue(new okhttp3.Callback() {
                @Override public void onFailure(okhttp3.Call ignored, java.io.IOException failure) {
                    complete.accept(null);
                }

                @Override public void onResponse(okhttp3.Call ignored, okhttp3.Response response) {
                    Reply result = null;
                    try (okhttp3.Response closed = response) {
                        if (response.code() == 200 && response.cacheControl().noStore()
                                && response.body() != null) {
                            var source = response.body().source();
                            if (!source.request(16385)) {
                                var json = com.google.gson.JsonParser.parseString(source.readUtf8());
                                result = new Reply(200, json.getAsJsonObject());
                            }
                        } else if (response.code() != 200) {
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
        var get = new Request.Builder().url(GroupChatWire.groupPath(origin, group)
                .addPathSegment("membership-authority").build()).header("Cache-Control", "no-store").build();
        Runnable cancel = transport.get(get, response -> {
            GroupCandidateWire parsed = null;
            if (response != null && response.status == 200) {
                try {
                    parsed = new GroupCandidateWire(group, account.userId(), serverSession, response.body);
                } catch (RuntimeException malformed) {
                    // A missing or inconsistent authority cannot admit any access.
                }
            }
            GroupCandidateWire result = parsed;
            request.dispatch(ui, current -> {
                try {
                    if (result != null) inspected.accept(result);
                } finally {
                    // No approved independent messaging grant or first-delivery contract.
                    current.deny();
                }
            });
        });
        request.onCancel(cancel);
    }
}
