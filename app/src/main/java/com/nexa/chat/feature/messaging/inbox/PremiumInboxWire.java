package com.nexa.chat.feature.messaging.inbox;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Inbox and C2 discovery decoder. No credentials, HTTP, UI, or guessed unread state. */
public final class PremiumInboxWire {
    private PremiumInboxWire() {}
    public static final class Page {
        public final String revision, nextCursor;
        public final List<PremiumInboxState.Summary> rows;
        private Page(String revision, String cursor, List<PremiumInboxState.Summary> rows) {
            this.revision = revision; this.nextCursor = cursor; this.rows = java.util.Collections.unmodifiableList(new ArrayList<>(rows));
        }
    }
    private static JsonObject object(JsonElement element) throws IOException {
        if (element == null || !element.isJsonObject()) throw new IOException("Invalid object");
        return element.getAsJsonObject();
    }
    private static JsonElement field(JsonObject obj, String name) throws IOException {
        if (!obj.has(name)) throw new IOException("Missing " + name);
        return obj.get(name);
    }
    private static String string(JsonElement e) throws IOException {
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString())
            throw new IOException("Expected string");
        return e.getAsString();
    }
    private static String nullableString(JsonElement e) throws IOException {
        return e.isJsonNull() ? null : string(e);
    }
    private static String decimal(JsonElement e) throws IOException {
        String s = string(e);
        if (!s.matches("0|[1-9][0-9]*") || s.length() > 256) throw new IOException("Invalid decimal");
        return s;
    }
    private static UUID uuid(JsonElement e) throws IOException {
        try {
            String s = string(e);
            UUID id = UUID.fromString(s);
            if (!id.toString().equals(s)) throw new IOException("Noncanonical UUID");
            return id;
        } catch (IllegalArgumentException ex) { throw new IOException("Invalid UUID", ex); }
    }
    private static UUID nullableUuid(JsonElement e) throws IOException {
        return e.isJsonNull() ? null : uuid(e);
    }
    private static boolean bool(JsonElement e) throws IOException {
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isBoolean())
            throw new IOException("Expected boolean");
        return e.getAsBoolean();
    }
    private static PremiumInboxState.Preview preview(JsonElement e, PremiumInboxState.Type type, boolean negotiated) throws IOException {
        if (e.isJsonNull()) return null;
        JsonObject p = object(e);
        if (p.size() != 6) throw new IOException("Unexpected preview shape");
        String kind = string(field(p, "kind"));
        // Unified inbox projects premium_kinds directly, with a null excerpt for typed content.
        if (!java.util.Arrays.asList("TEXT", "IMAGE", "VIDEO", "FILE", "VOICE", "LOCATION").contains(kind))
            throw new IOException("Invalid kind");
        String sender = nullableString(field(p,"senderDisplayName"));
        boolean own = bool(field(p,"own"));
        if (sender != null && (!negotiated || type != PremiumInboxState.Type.GROUP || own
                || sender.isEmpty() || sender.codePointCount(0, sender.length()) > 120
                || !java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(sender)))
            throw new IOException("Invalid sender disclosure");
        String excerpt = nullableString(field(p,"excerpt"));
        if (!"TEXT".equals(kind) && excerpt != null) throw new IOException("Invalid media excerpt");
        return new PremiumInboxState.Preview(uuid(field(p,"id")), decimal(field(p,"sequence")),
                own, sender, kind, excerpt);
    }
    public static final class Capabilities {
        public final boolean inbox, cursor, receipt, archive, work, sessions, passwordChange, globalUnread, premiumWss, reaction, reply, voice, location, timeline, groupMedia, groupInboxSender, personalQr;
        private Capabilities(boolean inbox, boolean cursor, boolean receipt,
                             boolean archive, boolean work, boolean sessions,
                             boolean passwordChange, boolean globalUnread, boolean premiumWss, boolean reaction, JsonObject features) throws IOException {
            this.passwordChange = passwordChange;
            this.globalUnread = inbox && globalUnread;
            this.premiumWss = inbox && premiumWss;
            this.reaction = inbox && reaction;
            this.timeline = inbox && features.has("canonical-timeline.v1") && bool(features.get("canonical-timeline.v1"));
            this.reply = timeline && features.has("reply.v1") && bool(features.get("reply.v1"));
            this.groupMedia = timeline && features.has("group-media.v1") && bool(features.get("group-media.v1"));
            this.voice = timeline && features.has("voice.v1") && bool(features.get("voice.v1"));
            this.location = timeline && features.has("location.v1") && bool(features.get("location.v1"));
            this.archive = inbox && archive;
            this.work = inbox && work;
            this.sessions = sessions;
            this.inbox = inbox;
            groupInboxSender = inbox && literalTrue(features.get("group-inbox-sender.v1"));
            personalQr = literalTrue(features.get("personal-qr.v1"));
            this.cursor = inbox && cursor;
            this.receipt = this.cursor && receipt;
        }
    }

    private static boolean literalTrue(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()
                && value.getAsBoolean();
    }

    public static boolean inboxCapability(String json) throws IOException {
        return capabilities(json).inbox;
    }

    public static Capabilities capabilities(String json) throws IOException {
        try {
            JsonObject root = object(JsonParser.parseString(json));
            if (!root.has("capabilities")) return new Capabilities(false, false, false, false, false, false, false, false, false, false, new JsonObject());
            JsonObject caps = object(root.get("capabilities"));
            JsonElement enabled = caps.get("inbox.v1");
            return new Capabilities(enabled != null && bool(enabled),
                    caps.has("read-cursor.v1") && bool(caps.get("read-cursor.v1")),
                    caps.has("read-receipt.v1") && bool(caps.get("read-receipt.v1")),
                    caps.has("chat-archive.v1") && bool(caps.get("chat-archive.v1")),
                    caps.has("work-classification.v1") && bool(caps.get("work-classification.v1")),
                    caps.has("session-management.v1") && bool(caps.get("session-management.v1")),
                    caps.has("password-change.v1") && bool(caps.get("password-change.v1")),
                    caps.has("global-unread.v1") && bool(caps.get("global-unread.v1")),
                    caps.has("premium-wss.v1") && bool(caps.get("premium-wss.v1")),
                    caps.has("reaction.v1") && bool(caps.get("reaction.v1")), caps);
        } catch (RuntimeException invalid) { throw new IOException("Invalid capabilities", invalid); }
    }
    static long bigint(String value) {
        if (value == null || !value.matches("0|[1-9][0-9]{0,18}"))
            throw new IllegalArgumentException("Invalid unsigned bigint");
        return Long.parseLong(value);
    }

    private static long preferenceRevision(JsonObject root) throws IOException {
        var revision = field(root, "revision");
        if (!revision.isJsonPrimitive() || !revision.getAsJsonPrimitive().isNumber())
            throw new IOException("Expected integer revision");
        try { return bigint(revision.getAsString()); }
        catch (IllegalArgumentException invalid) { throw new IOException("Invalid revision", invalid); }
    }

    static long preferences(String json, Set<UUID> admitted, Set<UUID> selected) throws IOException {
        JsonObject root = object(JsonParser.parseString(json));
        var rows = field(root, "conversations");
        if (root.size() != 2 || !rows.isJsonArray()) throw new IOException("Invalid preference snapshot");
        for (JsonElement item : rows.getAsJsonArray()) {
            UUID id = uuid(item);
            if (!admitted.contains(id) || !selected.add(id)) throw new IOException("Invalid preference row");
        }
        return preferenceRevision(root);
    }

    static long confirmation(String json, UUID conversation, String field, boolean expected) throws IOException {
        var root = object(JsonParser.parseString(json));
        if (root.size() != 3 || !conversation.equals(uuid(field(root, "conversationId")))
                || bool(field(root, field)) != expected) throw new IOException("Mismatched preference update");
        return preferenceRevision(root);
    }

    public static Page page(String json) throws IOException {
        return page(json, null);
    }

    /** Discovery belongs to this authenticated refresh, never to a previous session. */
    public static Page page(String json, Capabilities discovered) throws IOException {
        try {
            JsonObject root = object(JsonParser.parseString(json));
            if (root.size() != 3) throw new IOException("Unexpected page shape");
            String rev = decimal(field(root,"snapshotRevision"));
            String cursor = nullableString(field(root,"nextCursor"));
            if (cursor != null && !cursor.matches("[A-Za-z0-9_-]{102}")) throw new IOException("Invalid cursor");
            JsonElement items = field(root,"items");
            if (!items.isJsonArray()) throw new IOException("Invalid items");
            JsonArray array = items.getAsJsonArray();
            if (array.size() > 100) throw new IOException("Page overflow");
            List<PremiumInboxState.Summary> rows = new ArrayList<>();
            Set<UUID> seen = new HashSet<>();
            for (JsonElement element : array) {
                JsonObject row = object(element);
                if (row.size() != 12) throw new IOException("Unexpected summary shape");
                UUID id = uuid(field(row,"conversationId"));
                if (!seen.add(id)) throw new IOException("Duplicate conversation");
                PremiumInboxState.Type type;
                try { type = PremiumInboxState.Type.valueOf(string(field(row,"type"))); }
                catch (IllegalArgumentException ex) { throw new IOException("Invalid type", ex); }
                String title = nullableString(field(row,"title"));
                JsonElement avatar = field(row,"avatarRef");
                String ref = com.nexa.chat.feature.messaging.v4.PeerAvatar.reference(avatar);
                if (ref != null && type != PremiumInboxState.Type.DIRECT) throw new IOException("Invalid avatar scope");
                Instant updated = Instant.parse(string(field(row,"visibleUpdatedAt")));
                String revision = decimal(field(row,"revision"));
                String visibility = decimal(field(row,"visibilityRevision"));
                UUID direct = nullableUuid(field(row,"directAuthorityId"));
                UUID member = nullableUuid(field(row,"membershipPeriod"));
                if ((type == PremiumInboxState.Type.DIRECT && (direct == null || member != null))
                        || (type == PremiumInboxState.Type.GROUP && (member == null || direct != null)))
                    throw new IOException("Invalid lineage");
                PremiumInboxState.Preview last = preview(field(row,"lastVisibleMessage"),
                        type, discovered != null && discovered.groupInboxSender);
                JsonElement count = field(row, "unreadCount");
                Integer unread = null;
                if (!count.isJsonNull()) {
                    if (!count.isJsonPrimitive() || !count.getAsJsonPrimitive().isNumber())
                        throw new IOException("Invalid unread count");
                    unread = Math.toIntExact(bigint(count.getAsString()));
                }
                String through = nullableString(field(row, "readThrough"));
                if (through != null && bigint(through) == 0) throw new IOException("Invalid read threshold");
                rows.add(new PremiumInboxState.Summary(id, type, title, ref, updated,
                        revision, visibility, direct, member, last, unread, through));
            }
            return new Page(rev,cursor,rows);
        } catch (RuntimeException invalid) { throw new IOException("Invalid Inbox DTO", invalid); }
    }
}
