package com.nexa.chat.feature.messaging.realtime;

import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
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
                        } else if (response.code() == 204) {
                            result = new Reply(204, null);
                        } else if (!response.isSuccessful()) {
                            result = Reply.error(response.code(), response.cacheControl().noStore()
                                    ? errorCode(response.body()) : null);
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

    // Error envelopes are never forwarded to the host. Reject duplicate codes and trailing JSON.
    private static String errorCode(okhttp3.ResponseBody body) throws IOException {
        if (body == null || body.source().request(8193)) return null;
        try (var reader = new JsonReader(new StringReader(body.source().readUtf8()))) {
            reader.beginObject();
            String code = null;
            while (reader.hasNext()) {
                if (!"code".equals(reader.nextName())) {
                    reader.skipValue();
                } else {
                    if (code != null || reader.peek() != JsonToken.STRING) return null;
                    code = reader.nextString();
                }
            }
            reader.endObject();
            return reader.peek() == JsonToken.END_DOCUMENT ? code : null;
        } catch (IOException | IllegalStateException invalid) {
            return null;
        }
    }

    enum HistoryFailure {
        INVALID_CURSOR, HISTORY_UNAVAILABLE, NOT_FOUND, AUTHORITY_UNAVAILABLE, TRANSPORT, UNKNOWN;

        static HistoryFailure classify(int status, String code) {
            if (status == 400 && "INVALID_CURSOR".equals(code)) return INVALID_CURSOR;
            if (status == 409 && "HISTORY_UNAVAILABLE".equals(code)) return HISTORY_UNAVAILABLE;
            if (status == 404 && "NOT_FOUND".equals(code)) return NOT_FOUND;
            if (status == 503 && "AUTHORITY_UNAVAILABLE".equals(code)) return AUTHORITY_UNAVAILABLE;
            return UNKNOWN;
        }
    }

    static final class Reply {
        final int status;
        final JsonObject body;
        final HistoryFailure failure;
        final String code;
        final boolean sendRejected;

        Reply(int status, JsonObject body) {
            this(status, body, body != null && body.has("code") && body.get("code").isJsonPrimitive()
                    && body.getAsJsonPrimitive("code").isString() ? body.get("code").getAsString() : null);
        }

        private Reply(int status, JsonObject body, String code) {
            this.status = status;
            this.code = code;
            this.body = status >= 200 && status < 300 ? body : null;
            this.failure = HistoryFailure.classify(status, code);
            // Delivery authorization can fail after commit. Only pre-write errors prove rejection.
            sendRejected = (status == 400 && "INVALID_REQUEST".equals(code))
                    || (status == 409 && "IDEMPOTENCY_CONFLICT".equals(code));
        }

        static Reply error(int status, String code) {
            return new Reply(status, null, code);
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
