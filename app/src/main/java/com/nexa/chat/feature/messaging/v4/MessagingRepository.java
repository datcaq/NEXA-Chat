package com.nexa.chat.feature.messaging.v4;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.util.*;
import java.util.function.Supplier;
import static com.nexa.chat.feature.messaging.v4.MessagingContract.*;

/** One foreground owner. All methods run on its serial dispatcher. */
public final class MessagingRepository implements AutoCloseable {
    private final Scope scope;
    private final Supplier<Scope> live;
    private final MessagingContract port;
    private final Map<UUID, Request> pending = new LinkedHashMap<>();
    private final Map<UUID, UUID> archived = new HashMap<>();
    private final Map<UUID, Request> requestRows = new LinkedHashMap<>();
    private final Map<UUID, Request> peers = new HashMap<>();
    private final Map<UUID, Command> inFlight = new HashMap<>();
    private long revision = -1;
    private Object generation = new Object();
    private boolean retired, ready;
    private final Map<UUID, Supplier<Boolean>> grants = new HashMap<>();

    public MessagingRepository(Scope scope, Supplier<Scope> live, MessagingContract port) {
        this.scope = Objects.requireNonNull(scope);
        this.live = Objects.requireNonNull(live);
        this.port = Objects.requireNonNull(port);
    }

    private boolean current() {
        if (!retired && !scope.equals(live.get())) close();
        return !retired;
    }

    public Object generation() { return generation; }

    public void reconnect() {
        generation = new Object();
        pending.clear();
        requestRows.clear();
        peers.clear();
        archived.clear();
        ready = false;
        inFlight.values().removeIf(c -> c.authorityId != null);
        grants.clear();
    }


    /** Complete authorized snapshot, never inferred from local message arrival. */
    public boolean replace(Object ticket, Scope owner, long next, List<Request> requests, Map<UUID, UUID> archive) {
        if (archive == null || requests == null || !current() || ticket != generation || !scope.equals(owner) || next < 0
                || next < revision || ready && next == revision) return false;
        for (UUID id : archive.keySet()) if (id == null || archive.get(id) == null) return false;
        Map<UUID, Request> rows = new LinkedHashMap<>();
        for (Request row : requests) {
            if (row == null || (!scope.account().equals(row.recipient) && !scope.account().equals(row.sender))
                    || rows.put(row.id, row) != null) return false;
        }
        // Reject conflicting directions as one invalid snapshot. Never pick a winner by order.
        Map<UUID, Request> activePairs = new HashMap<>();
        for (Request row : rows.values()) if (row.status == Status.PENDING) {
            UUID peer = scope.account().equals(row.recipient) ? row.sender : row.recipient;
            if (activePairs.put(peer, row) != null) return false;
        }
        requestRows.clear();
        requestRows.putAll(rows);
        pending.clear();
        peers.clear();
        peers.putAll(activePairs);
        for (Request row : rows.values()) if (row.status == Status.PENDING
                && scope.account().equals(row.recipient)) pending.put(row.id, row);
        archived.clear();
        archived.putAll(archive);
        revision = next;
        ready = true;
        inFlight.values().removeIf(c -> !eligible(c.target, c.action, c.authorityId)
                || c.authorityId != null && c.expectedRevision != revision
                || c.authorityId == null && c.expectedRevision != null && c.expectedRevision != pending.get(c.target).revision
                || !grants.getOrDefault(c.target, () -> true).get());
        grants.keySet().retainAll(inFlight.keySet());
        return true;
    }

    public List<Request> requests() {
        return current() ? new ArrayList<>(pending.values()) : Collections.emptyList();
    }

    /** Authorized decision history and pending rows. This never grants access to a chat. */
    public List<Request> requestRows(boolean sent) {
        if (!current() || !ready) return Collections.emptyList();
        List<Request> result = new ArrayList<>();
        for (Request row : requestRows.values())
            if (scope.account().equals(row.sender) == sent) result.add(row);
        return result;
    }

    public boolean ownsRequest(Request row) {
        return current() && ready && row != null && requestRows.get(row.id) == row;
    }

    /** Both directions occupy the same pair. The recipient alone may decide. */
    public Request pendingWith(UUID peer) {
        return current() && ready ? peers.get(peer) : null;
    }

    boolean snapshotReady() { return current() && ready; }

    public Integer unreadRequests() {
        if (!snapshotReady() || !port.includesRequests()) return null;
        int count = 0;
        for (Request row : pending.values()) if (row.unread) count++;
        return count;
    }

    public List<Summary> filter(PremiumInboxState inbox, List<Summary> rows, boolean archivedOnly) {
        Map<UUID, Summary> result = new LinkedHashMap<>();
        if (current() && ready) for (Summary row : rows) {
            if (inbox.owns(scope, row) && authority(row).equals(archived.get(row.conversationId())) == archivedOnly)
                result.put(row.conversationId(), row);
        }
        return new ArrayList<>(result.values());
    }

    /** Count the whole authorized Inbox before applying search, Work or conversation-type filters. */
    public Long unread(PremiumInboxState inbox, boolean archivedOnly) {
        if (!current() || !ready || !inbox.valid()) return null;
        long total = 0;
        for (Summary row : inbox.rows(Filter.ALL)) {
            if (!inbox.owns(scope, row)) return null;
            if (authority(row).equals(archived.get(row.conversationId())) != archivedOnly) continue;
            if (row.unreadCount() == null) return null;
            total += row.unreadCount();
        }
        return total;
    }

    private static boolean preference(Action action) {
        return action == Action.ARCHIVE || action == Action.UNARCHIVE;
    }

    public boolean savingArchive() {
        if (!current()) return false;
        for (Command command : inFlight.values()) if (preference(command.action)) return true;
        return false;
    }

    private static UUID authority(Summary row) {
        return row.directAuthorityId() != null ? row.directAuthorityId() : row.membershipPeriod();
    }

    public boolean request(UUID recipient) {
        return submit(recipient, Action.REQUEST, null);
    }

    public boolean decide(UUID request, boolean accept) {
        return submit(request, accept ? Action.ACCEPT : Action.REJECT, null);
    }

    public boolean archive(PremiumInboxState inbox, Summary row, boolean value) {
        if (!current() || savingArchive() || row == null || !inbox.owns(scope, row)) return false;
        UUID id = row.conversationId();
        if (!submit(id, value ? Action.ARCHIVE : Action.UNARCHIVE, authority(row))) return false;
        if (inFlight.containsKey(id)) {
            var original = new java.lang.ref.WeakReference<>(row);
            grants.put(id, () -> {
                Summary active = original.get();
                return active != null && inbox.owns(scope, active);
            });
        }
        return true;
    }

    private boolean eligible(UUID target, Action action, UUID authority) {
        if (action == Action.REQUEST) return target != null && !target.equals(scope.account()) && !peers.containsKey(target);
        if (action == Action.ARCHIVE || action == Action.UNARCHIVE)
            return authority.equals(archived.get(target)) == (action == Action.UNARCHIVE);
        return pending.containsKey(target);
    }

    private Long expectedRevision(UUID target, Action action) {
        if (action == Action.REQUEST) return null;
        return action == Action.ACCEPT || action == Action.REJECT ? pending.get(target).revision : revision;
    }

    /** Local archive-filter diagnostic only. Never use this subtotal for the account badge. */
    Long visibleUnreadSubtotal(PremiumInboxState inbox) {
        if (!current() || !ready || !inbox.valid()) return null;
        long total = 0;
        for (Summary row : inbox.rows(Filter.ALL)) {
            if (!inbox.owns(scope,row)) return null;
            if (authority(row).equals(archived.get(row.conversationId()))) continue;
            if (row.unreadCount() == null) return null;
            total += row.unreadCount();
        }
        return total;
    }

    private boolean submit(UUID target, Action action, UUID authority) {
        if (!current() || !ready || !eligible(target, action, authority) || inFlight.containsKey(target)) return false;
        Command command = new Command(scope, target, action,
                expectedRevision(target, action), authority);
        inFlight.put(target, command);
        try {
            if (port.submit(command)) return true;
        } catch (RequestTransport.Denied denied) {
            inFlight.remove(target,command);
            throw denied;
        }
        inFlight.remove(target, command);
        return false;
    }

    public boolean retry(Object ticket, Command command) {
        return current() && ready && generation == ticket && command != null
                && inFlight.get(command.target) == command
                && grants.getOrDefault(command.target, () -> true).get() && port.submit(command);
    }

    public boolean rejected(Object ticket, Command command) {
        if (!current() || generation != ticket || command == null || !inFlight.remove(command.target, command))
            return false;
        grants.remove(command.target);
        return true;
    }

    @Override public void close() {
        retired = true;
        reconnect();
        inFlight.clear();
        grants.clear();
    }
}
