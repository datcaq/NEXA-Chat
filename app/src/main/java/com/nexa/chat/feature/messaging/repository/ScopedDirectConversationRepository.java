package com.nexa.chat.feature.messaging.repository;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nexa.chat.feature.messaging.model.Conversation;
import com.nexa.chat.feature.messaging.model.ConversationType;
import com.nexa.chat.feature.messaging.model.Message;
import com.nexa.chat.feature.messaging.model.OutboxEntry;
import com.nexa.chat.feature.messaging.model.ServerMessage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BooleanSupplier;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;

/** DIRECT metadata adapter. Sending and history remain in the existing realtime flow. */
public final class ScopedDirectConversationRepository implements ConversationRepository {
    private static final int PAGE_SIZE = 50;
    private static final int MAX_PAGES = 20;
    private static final long MAX_RESPONSE_BYTES = 256 * 1024;
    private final Call.Factory client;
    private final HttpUrl endpoint;
    private final BooleanSupplier current;

    public ScopedDirectConversationRepository(Call.Factory client, HttpUrl origin, BooleanSupplier current) {
        this.client = client;
        this.current = current;
        endpoint = origin.newBuilder().encodedPath("/api/v1/conversations")
                .query(null).fragment(null).build();
    }

    @Override public CompletionStage<List<Conversation>> listConversations() {
        var result = new CompletableFuture<List<Conversation>>();
        page(result, new LinkedHashMap<>(), new HashSet<>(), null, 0);
        return result;
    }

    private void page(CompletableFuture<List<Conversation>> result,
            LinkedHashMap<String, Conversation> rows, HashSet<String> cursors, String cursor, int count) {
        if (result.isDone()) return;
        if (!current.getAsBoolean() || count == MAX_PAGES) {
            result.completeExceptionally(new IOException("DIRECT list unavailable"));
            return;
        }
        var url = endpoint.newBuilder().addQueryParameter("type", "DIRECT")
                .addQueryParameter("limit", Integer.toString(PAGE_SIZE));
        if (cursor != null) url.addQueryParameter("cursor", cursor);
        var builder = new Request.Builder().url(url.build()).get();
        if (com.nexa.chat.BuildConfig.STAGE_PEER_AVATAR) builder.header("X-Nexa-Peer-Avatar","1");
        client.newCall(builder.build()).enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException failure) {
                result.completeExceptionally(new IOException("DIRECT list unavailable"));
            }

            @Override public void onResponse(Call call, Response response) {
                try (Response owned = response) {
                    if (!current.getAsBoolean() || owned.code() != 200 || owned.body() == null) {
                        throw new IOException("DIRECT list unavailable");
                    }
                    var body = owned.peekBody(MAX_RESPONSE_BYTES + 1).bytes();
                    if (body.length > MAX_RESPONSE_BYTES) throw new IOException("DIRECT page too large");
                    var document = JsonParser.parseString(new String(body, java.nio.charset.StandardCharsets.UTF_8))
                            .getAsJsonObject();
                    var items = document.getAsJsonArray("items");
                    if (items.size() > PAGE_SIZE) throw new IOException("DIRECT page overflow");
                    for (var item : items) {
                        var row = item.getAsJsonObject();
                        if (!"DIRECT".equals(string(row, "type"))) throw new IOException("Unexpected type");
                        var id = uuid(row, "id");
                        var peer = uuid(row, "peerUserId");
                        rows.putIfAbsent(id, new Conversation(id, ConversationType.DIRECT,
                                string(row, "title"), null, string(row, "createdAt"),
                                string(row, "updatedAt"), peer,
                                !row.has("directAuthorityId") || row.get("directAuthorityId").isJsonNull()
                                        ? null : UUID.fromString(uuid(row, "directAuthorityId")),
                                com.nexa.chat.feature.messaging.v4.PeerAvatar.reference(row.get("avatarRef"))));
                    }
                    if (!current.getAsBoolean()) throw new IOException("DIRECT scope retired");
                    if (document.get("nextCursor").isJsonNull()) {
                        result.complete(Collections.unmodifiableList(new ArrayList<>(rows.values())));
                    } else {
                        var next = string(document, "nextCursor");
                        if (next.isEmpty() || !cursors.add(next)) throw new IOException("Invalid DIRECT cursor");
                        page(result, rows, cursors, next, count + 1);
                    }
                } catch (IOException | RuntimeException invalid) {
                    result.completeExceptionally(new IOException("DIRECT list unavailable"));
                }
            }
        });
    }

    private static String string(JsonObject object, String key) throws IOException {
        var value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IOException("Invalid DIRECT metadata");
        }
        return value.getAsString();
    }

    private static String uuid(JsonObject object, String key) throws IOException {
        var id = string(object, key);
        if (!UUID.fromString(id).toString().equals(id)) throw new IOException("Invalid DIRECT identifier");
        return id;
    }

    private static <T> CompletionStage<T> unsupported() {
        var result = new CompletableFuture<T>();
        result.completeExceptionally(new UnsupportedOperationException("Use the existing DIRECT chat flow"));
        return result;
    }

    @Override public CompletionStage<Conversation> openDirect(String peer) { return unsupported(); }
    @Override public CompletionStage<List<ServerMessage>> listMessages(String id) { return unsupported(); }
    @Override public CompletionStage<MessagePage> loadMessages(String id, Long before, int limit) {
        return unsupported();
    }
    @Override public CompletionStage<List<OutboxEntry>> listOutbox(String id) { return unsupported(); }
    @Override public CompletionStage<OutboxEntry> send(Message message) { return unsupported(); }
    @Override public CompletionStage<Void> markRead(String id, ServerMessage through) { return unsupported(); }
}
