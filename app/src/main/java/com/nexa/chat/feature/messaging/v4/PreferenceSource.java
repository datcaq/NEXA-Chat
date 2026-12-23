package com.nexa.chat.feature.messaging.v4;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxWire.Capabilities;
import java.util.*;
import java.util.function.*;
import okhttp3.*;
import static com.nexa.chat.feature.messaging.v4.V4Http.*;

/** One source per foreground Inbox owner. No optimistic writes or durable cache. */
public final class PreferenceSource implements MessagingContractAdapter.Source, WorkSyncAdapter.Source, AutoCloseable {
    private final V4Http http;
    private final PremiumInboxState inbox;
    private final Supplier<Capabilities> discovery;
    private final Runnable refresh;
    private final Consumer<Integer> error;
    private Domain archive, work;
    private boolean archiveFailed;

    private void failed(boolean classification, int status) {
        if (!classification) archiveFailed = true;
        error.accept(status);
    }

    public boolean archiveFailed() { return archiveFailed; }

    public PreferenceSource(V4Http http, PremiumInboxState inbox, Supplier<Capabilities> discovery,
                            Runnable refresh, Consumer<Integer> error) {
        this.http = http;
        this.inbox = inbox;
        this.discovery = discovery;
        this.refresh = refresh;
        this.error = error;
    }

    private static UUID authority(Summary row) {
        return row.directAuthorityId()==null ? row.membershipPeriod() : row.directAuthorityId();
    }

    private final class Domain implements Runnable {
        final boolean classification;
        final String path, field;
        final String snapshot = inbox.snapshotRevision();
        final Capabilities caps = discovery.get();
        final Map<UUID,Summary> rows = new HashMap<>();
        Runnable cancel = () -> {};
        long revision = -1;
        boolean writing, disposed;

        Domain(boolean classification) {
            this.classification = classification;
            path = classification ? "work-classification" : "archive";
            field = classification ? "work" : "archived";
            for (Summary row : inbox.rows(Filter.ALL)) rows.put(row.conversationId(),row);
        }

        boolean current() {
            if (disposed || !http.live() || !inbox.valid() || !snapshot.equals(inbox.snapshotRevision())
                    || discovery.get()!=caps || caps==null || !(classification ? caps.work : caps.archive)) return false;
            for (Summary row : rows.values()) if (!inbox.owns(http.owner,row)) return false;
            return true;
        }

        public void run() {
            disposed = true;
            cancel.run();
            rows.clear();
        }

        void read(Consumer<Map<UUID,UUID>> receive) {
            cancel = http.send(http.request(path).build(),this::current,(status,body) -> {
                if (status!=200) { failed(classification,status); return; }
                Map<UUID,UUID> selected = new LinkedHashMap<>();
                try {
                    require(body.size()==2);
                    long version = revision(body);
                    Set<UUID> unique = new HashSet<>();
                    for (JsonElement item : body.getAsJsonArray("conversations")) {
                        require(item.isJsonPrimitive() && item.getAsJsonPrimitive().isString());
                        UUID id = UUID.fromString(item.getAsString());
                        require(id.toString().equalsIgnoreCase(item.getAsString()) && unique.add(id));
                        // GET is account-wide. A filtered Inbox can contain a strict subset.
                        if (rows.containsKey(id)) selected.put(id,authority(rows.get(id)));
                    }
                    revision = version;
                } catch (RuntimeException bad) { failed(classification,-1); return; }
                receive.accept(selected);
            });
        }

        boolean put(UUID operation,UUID conversation,UUID grant,long expected,boolean desired) {
            if (!current() || writing || (classification ? archive : work) != null
                    && (classification ? archive : work).writing || revision<0 || expected!=revision || !rows.containsKey(conversation)
                    || !authority(rows.get(conversation)).equals(grant)) return false;
            JsonObject json = new JsonObject();
            json.addProperty("operationId",operation.toString());
            json.addProperty("authorityId",grant.toString());
            json.addProperty("expectedRevision",expected);
            json.addProperty(field,desired);
            writing = true;
            var request = http.request(path+"/"+conversation)
                    .put(RequestBody.create(json.toString(),MediaType.get("application/json"))).build();
            cancel = http.send(request,this::current,(status,body) -> {
                if (status==200) {
                    try {
                        require(body.size()==3 && conversation.equals(id(body,"conversationId"))
                                && flag(body,field)==desired);
                        long result = revision(body);
                        require(result==expected || expected<Long.MAX_VALUE && result==expected+1);
                    } catch (RuntimeException invalid) { status = -1; }
                }
                // Even a valid replay may describe an older commit. Discard both bindings
                // and partition cursors before admitting another operation.
                invalidate();
                if (status!=200) error.accept(status);
                refresh.run();
            });
            return true;
        }
    }

    void reload() { refresh.run(); }

    public boolean archiveEnabled() {
        var caps = discovery.get();
        return http.live() && caps!=null && caps.archive;
    }

    @Override public boolean enabled(Scope owner) {
        var caps = discovery.get();
        return http.owner.equals(owner) && http.live() && caps!=null && caps.work;
    }

    @Override public boolean includesRequests() { return false; }

    @Override public Runnable subscribe(Scope scope, MessagingContractAdapter.Receiver receiver) {
        if (!http.owner.equals(scope) || !archiveEnabled() || !inbox.valid()) return () -> {};
        if (archive!=null) archive.run();
        archiveFailed = false;
        Domain d = archive = new Domain(false);
        d.read(selected -> receiver.snapshot(scope,d.revision,Collections.emptyList(),selected));
        return d;
    }

    @Override public Runnable subscribe(Scope scope,String snapshot,Consumer<WorkSyncAdapter.Snapshot> receiver) {
        if (!enabled(scope) || !inbox.valid() || !snapshot.equals(inbox.snapshotRevision())) return () -> {};
        if (work!=null) work.run();
        Domain d = work = new Domain(true);
        d.read(selected -> receiver.accept(new WorkSyncAdapter.Snapshot(scope,snapshot,d.revision,selected.keySet())));
        return d;
    }

    @Override public boolean submit(Command c) {
        return archive!=null && http.owner.equals(c.scope) && c.expectedRevision!=null
                && (c.action==Action.ARCHIVE || c.action==Action.UNARCHIVE)
                && archive.put(c.operation,c.target,c.authorityId,c.expectedRevision,c.action==Action.ARCHIVE);
    }

    @Override public boolean submit(Scope scope,WorkSyncAdapter.Change c) {
        return work!=null && http.owner.equals(scope)
                && work.put(c.operationId,c.conversationId,c.authorityId,c.expectedRevision,c.work);
    }

    public void invalidate() {
        if (archive!=null) archive.run();
        if (work!=null) work.run();
        archiveFailed = false;
        archive = work = null;
    }

    @Override public void close() { invalidate(); http.close(); }
}
