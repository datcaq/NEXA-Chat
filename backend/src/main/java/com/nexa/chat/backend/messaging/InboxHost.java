package com.nexa.chat.backend.messaging;

import com.nexa.chat.backend.groups.GroupMessageMembershipFence;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Service for the disposable Inbox candidate. */
final class InboxHost {
  record Item(UUID conversation, String type, String title, Instant updatedAt, UUID lineage, long visibilityRevision,
              InboxProjection.Preview preview, String avatarRef, Long unreadCount, Long readThrough) {
    @Override public String toString() { return "Item[redacted]"; }
  }
  record Result(List<Item> items, String next, String revision) {
    @Override public String toString() { return "Result[redacted]"; }
  }

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final PersistentDirectRestPolicy policy;
  private final DirectMessageStore store;
  private final GroupMessageMembershipFence groups;
  private final InboxPages pages;

  InboxHost(JdbcTemplate jdbc, PlatformTransactionManager manager, TransactionSessionFence sessions,
            GroupMessageMembershipFence groups, Clock clock, SecretKey key, Duration ttl) {
    this.jdbc = jdbc;
    this.groups = groups;
    tx = new TransactionTemplate(manager);
    policy = new PersistentDirectRestPolicy(jdbc, manager, sessions);
    store = new DirectMessageStore(jdbc);
    pages = new InboxPages(new InboxProjection(jdbc), clock, key, ttl);
  }

  Result page(Authentication authentication, InboxPages.Filter filter, int limit, String token) {
    var principal = DirectVerifiedPrincipal.from(authentication);
    if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException();
    if (filter == null || limit < 1 || limit > 100) throw new IllegalArgumentException();
    return tx.execute(status -> {
      var actor = principal.ownerCaller();
      var id = policy.authenticate(principal);
      store.limitLockWait();
      // GROUP writers lock conversation before session. Hold these in database UUID order.
      var rooms = jdbc.queryForList("""
          select c.id from conversations c join conversation_members cm on cm.conversation_id=c.id
          where c.type='GROUP' and cm.user_id=? and cm.status='ACTIVE'
          order by c.id for update of c
          """, UUID.class, id);
      var direct = new ArrayList<DirectMessageStore.DirectRow>();
      if (filter == InboxPages.Filter.ALL) {
        UUID after = null;
        while (true) {
          var batch = store.directCandidates(id, after, 1024);
          direct.addAll(batch);
          if (batch.size() < 1024) break;
          after = batch.getLast().id();
        }
      }
      // Sort pair locks across the entire set, never per discovery batch.
      store.lockAuthority(direct);
      policy.requireCurrentSession(principal, id);
      if (!direct.isEmpty()) policy.lockAccounts(direct.stream().map(DirectMessageStore.DirectRow::pair).toList());
      var titles = new HashMap<UUID,String>();
      var scopes = new ArrayList<InboxProjection.Scope>();
      for (var row : direct) {
        var metadata = policy.metadata(principal, row.pair(), row.id());
        if (metadata.isEmpty()) continue;
        long watermark = store.watermark(row.id());
        var history = policy.history(principal, row.pair(), row.id(), watermark);
        if (history.isEmpty()) continue;
        var title = metadata.get().visiblePeerTitle();
        titles.put(row.id(), title == null || title.isBlank() ? "Direct chat" : title);
        scopes.add(new InboxProjection.Scope(row.id(), metadata.get().activeGrant(), watermark,
            history.get().revision(), titles.get(row.id())));
      }
      for (UUID room : rooms) {
        groups.requireActive(actor, room);
        scopes.add(jdbc.queryForObject("""
            select c.title,p.id,p.visibility_revision,s.last_sequence
            from conversations c join group_candidate_membership_periods p on p.conversation_id=c.id
            join group_candidate_streams s on s.conversation_id=c.id
            join nexa_relationship_candidate.account_eligibility e on e.user_id=p.user_id and e.eligible
            where c.id=? and p.user_id=? and p.ended_at is null for share of p,e
            """, (rs, n) -> {
              titles.put(room, rs.getString(1));
              return new InboxProjection.Scope(room, rs.getObject(2, UUID.class), rs.getLong(4), rs.getLong(3), rs.getString(1));
            }, room, id));
      }
      var page = pages.page(actor, scopes, filter, limit, token);
      policy.requireCurrentSession(principal, id);
      return new Result(page.items().stream().map(row -> new Item(row.conversation(), row.type(),
          titles.get(row.conversation()), row.visibleUpdatedAt(), row.lineage(), row.visibilityRevision(), row.last(), null, null, null)).toList(), page.next(), page.snapshotRevision());
    });
  }
}
