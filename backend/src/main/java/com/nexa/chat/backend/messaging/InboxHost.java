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
  private final boolean unified;
  private final boolean groupSender;

  InboxHost(JdbcTemplate jdbc, PlatformTransactionManager manager, TransactionSessionFence sessions,
            GroupMessageMembershipFence groups, Clock clock, SecretKey key, Duration ttl) {
    this(jdbc,manager,sessions,groups,clock,key,ttl,false);
  }
  InboxHost(JdbcTemplate jdbc, PlatformTransactionManager manager, TransactionSessionFence sessions,
            GroupMessageMembershipFence groups, Clock clock, SecretKey key, Duration ttl,boolean unified) {
    this(jdbc,manager,sessions,groups,clock,key,ttl,unified,false);
  }
  InboxHost(JdbcTemplate jdbc, PlatformTransactionManager manager, TransactionSessionFence sessions,
            GroupMessageMembershipFence groups, Clock clock, SecretKey key, Duration ttl, boolean unified,
            boolean groupSender) {
    this.groupSender = groupSender;
    this.unified=unified;
    this.jdbc = jdbc;
    this.groups = groups;
    tx = new TransactionTemplate(manager);
    policy = new PersistentDirectRestPolicy(jdbc, manager, sessions);
    store = new DirectMessageStore(jdbc);
    pages = new InboxPages(new InboxProjection(jdbc,unified), clock, key, ttl);
  }

  JdbcTemplate storage() { return jdbc; }

  Result page(Authentication authentication, InboxPages.Filter filter, int limit, String token) {
    return page(authentication, filter, limit, token, false);
  }

  Result progressPage(Authentication authentication, InboxPages.Filter filter, int limit, String token) {
    return page(authentication, filter, limit, token, true);
  }

  private Result page(Authentication authentication, InboxPages.Filter filter, int limit, String token, boolean enabled) {
    return page(authentication,filter,limit,token,enabled,null);
  }

  Result page(Authentication authentication, InboxPages.Filter filter, int limit, String token,
              boolean enabled, Boolean archived) {
    if (filter == null || limit < 1 || limit > 100) throw new IllegalArgumentException();
    return admitted(authentication, filter, (actor, scopes) -> {
      var states = new HashMap<UUID,RecipientProgress.State>();
      String partition = "";
      if (archived != null) {
        var preferences = new Preferences(jdbc,actor.userId(),"archived");
        var selected = preferences.selected();
        scopes = scopes.stream().filter(s ->
            selected.contains(new Preferences.Key(s.conversation(),s.lineage())) == archived).toList();
        partition = "archive/"+archived+"/"+preferences.revision();
      }
      var avatars = new HashMap<UUID,String>();
      for (var scope : scopes) avatars.put(scope.conversation(),scope.avatarRef());
      var page = pages.page(actor, scopes, filter, limit, token,
          enabled ? new RecipientProgress(this) : null, states, partition);
      return new Result(page.items().stream().map(row -> {
        var state = states.get(row.conversation());
        return new Item(row.conversation(), row.type(),
          row.admittedTitle(), row.visibleUpdatedAt(), row.lineage(), row.visibilityRevision(),
          row.last(), avatars.get(row.conversation()), state == null ? null : state.unread(), state == null ? null : state.sequence());
      }).toList(), page.next(), page.snapshotRevision());
    });
  }

  Long globalUnread(Authentication auth) {
    return admitted(auth, InboxPages.Filter.ALL, (actor, scopes) -> {
      var archived = new Preferences(jdbc,actor.userId(),"archived").selected();
      var visible = scopes.stream().filter(scope -> !archived.contains(
          new Preferences.Key(scope.conversation(),scope.lineage()))).toList();
      var progress = new RecipientProgress(this);
      long total = 0;
      for (var row : new InboxProjection(jdbc,unified).load(actor,visible)) {
        var state = progress.projected(actor.userId(),row);
        if (state == null || state.unread() > Long.MAX_VALUE-total) return null;
        total += state.unread();
      }
      return total;
    });
  }

  // Internal receipt candidate uses the same discovery, admission and final session check.
  <T> T withScope(Authentication auth, UUID conversation, UUID lineage, long revision,
                  java.util.function.BiFunction<UUID, InboxProjection.Row, T> operation) {
    return admitted(auth, InboxPages.Filter.ALL, (actor, scopes) -> {
      var matching = scopes.stream().filter(scope -> scope.conversation().equals(conversation)
          && scope.lineage().equals(lineage)).toList();
      var rows = new InboxProjection(jdbc,unified).load(actor, matching);
      if (rows.size() != 1) throw DirectRestErrors.NOT_FOUND.failure();
      var row = rows.getFirst();
      if (row.visibilityRevision() != revision) throw DirectRestErrors.MEMBERSHIP_CHANGED.failure();
      return operation.apply(actor.userId(), row);
    });
  }

  <T> T admitted(Authentication authentication, InboxPages.Filter filter,
      java.util.function.BiFunction<CombinedDirectBackend.VerifiedCaller, List<InboxProjection.Scope>, T> work) {
    var principal = DirectVerifiedPrincipal.from(authentication);
    if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException();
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
      if (filter != InboxPages.Filter.GROUP || groupSender) {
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
      var scopes = new ArrayList<InboxProjection.Scope>();
      // Reuse fenced directional metadata. A shared room alone never authorizes a profile.
      var names = new HashMap<UUID,String>();
      for (var row : direct) {
        var metadata = policy.metadata(principal, row.pair(), row.id());
        if (metadata.isEmpty()) continue;
        if (groupSender) {
          var pair = row.pair();
          var peer = id.equals(pair.low()) ? pair.high() : pair.low();
          String name = metadata.get().visiblePeerTitle();
          if (name != null && !name.matches("[+0-9(). -]+") && name.codePoints().noneMatch(Character::isISOControl))
            names.put(peer,name);
          if (filter == InboxPages.Filter.GROUP) continue;
        }
        long watermark = store.watermark(row.id());
        var history = policy.history(principal, row.pair(), row.id(), watermark);
        if (history.isEmpty()) continue;
        var title = metadata.get().visiblePeerTitle();
        scopes.add(new InboxProjection.Scope(row.id(), metadata.get().activeGrant(), watermark,
            history.get().revision(), title == null || title.isBlank() ? null : title,metadata.get().avatarRef()));
      }
      for (UUID room : rooms) {
        groups.requireActive(actor, room);
        scopes.add(jdbc.queryForObject("""
            select c.title,p.id,p.visibility_revision,s.last_sequence,m.id,sp.user_id
            from conversations c join group_candidate_membership_periods p on p.conversation_id=c.id
            join group_candidate_streams s on s.conversation_id=c.id
            join nexa_relationship_candidate.account_eligibility e on e.user_id=p.user_id and e.eligible
            left join group_candidate_text_messages m on m.conversation_id=c.id
              and m.server_sequence=s.last_sequence and m.server_sequence>=p.first_visible_sequence
            left join group_candidate_membership_periods sp on sp.id=m.sender_period_id
              and sp.conversation_id=c.id and sp.user_id=m.sender_id and sp.ended_at is null
              and exists(select 1 from conversation_members cm where cm.conversation_id=c.id
                         and cm.user_id=sp.user_id and cm.status='ACTIVE')
            where c.id=? and p.user_id=? and p.ended_at is null for share of p,e
            """, (rs, n) -> {
              return new InboxProjection.Scope(room, rs.getObject(2, UUID.class), rs.getLong(4), rs.getLong(3),
                  rs.getString(1), null, rs.getObject(5,UUID.class), names.get(rs.getObject(6,UUID.class)));
            }, room, id));
      }
      T result = work.apply(actor, List.copyOf(scopes));
      policy.requireCurrentSession(principal, id);
      return result;
    });
  }
}
