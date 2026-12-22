package com.nexa.chat.backend.privacy;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ContactsCandidate
final class ContactsService {
  private static final String S = "nexa_relationship_candidate.";
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transaction;
  private final TransactionSessionFence sessions;
  private final RelationshipPairFence fence;
  private final RelationshipAuthority authority;
  private final PostgresRelationshipReader reader;
  private final PostgresRelationshipWriter writer;

  ContactsService(JdbcTemplate jdbc, PlatformTransactionManager manager, TransactionSessionFence sessions,
      RelationshipAuthority authority, PostgresRelationshipReader reader, PostgresRelationshipWriter writer) {
    this.jdbc = jdbc;
    transaction = new TransactionTemplate(manager);
    transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    this.sessions = sessions;
    fence = new RelationshipPairFence(jdbc);
    this.authority = authority;
    this.reader = reader;
    this.writer = writer;
  }

  record Person(UUID id, String displayName,
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
      String avatarRef) {
    Person(UUID id,String displayName) { this(id,displayName,null); }
  }
  record Search(Person person, String friendship) {}
  record Invitation(UUID id, UUID recipient, Person sender) {}
  record Receipt(UUID id, String status) {}
  private record Request(UUID id, UUID pairId, AccountPair pair, boolean low, String status) {
    UUID sender() { return low ? pair.low() : pair.high(); }
    UUID recipient() { return low ? pair.high() : pair.low(); }
  }
  private record PairRow(UUID id, AccountPair pair) {}

  Search search(VerifiedCaller actor, String phone) {
    return run(() -> {
      UUID peer = jdbc.query("select user_id from nexa_auth_candidate.accounts where phone_e164=?",
          (rs, index) -> rs.getObject(1, UUID.class), phone).stream().findFirst().orElse(null);
      if (peer == null || actor.userId().equals(peer)) {
        lockSession(actor);
        throw ContactsFailure.NOT_FOUND.error();
      }
      AccountPair pair = pair(actor.userId(), peer);
      lock(actor, List.of(pair));
      discover(actor, pair);
      String state = jdbc.query("""
          select case when f.active then 'FRIEND' when r.id is not null then 'REQUEST_SENT'
                      else 'AVAILABLE' end
            from nexa_relationship_candidate.relationship_pairs p
            left join nexa_relationship_candidate.friendships f on f.pair_id=p.id
            left join nexa_relationship_candidate.friend_requests r on r.pair_id=p.id and r.status='PENDING'
               and r.requester_is_low=?
           where p.account_low=? and p.account_high=?
          """, (rs, index) -> rs.getString(1), actor.userId().equals(pair.low()), pair.low(), pair.high())
          .stream().findFirst().orElse("AVAILABLE");
      return new Search(person(peer), state);
    });
  }

  Receipt send(VerifiedCaller actor, UUID peer, UUID operation) {
    return run(() -> {
      if (actor.userId().equals(peer)) throw ContactsFailure.NOT_FOUND.error();
      AccountPair pair = pair(actor.userId(), peer);
      fence.lock(List.of(pair));
      fence.lockClientKey(actor.userId(), operation);
      // Acquire relationship FK locks before eligibility locks, as in the shared writer.
      jdbc.update("""
          insert into nexa_relationship_candidate.relationship_pairs(account_low,account_high)
          select l.user_id,h.user_id from nexa_auth_candidate.accounts l
          join nexa_auth_candidate.accounts h on h.user_id=? where l.user_id=?
          on conflict do nothing
          """, pair.high(), pair.low());
      lockSession(actor);
      discover(actor, pair);
      UUID pairId = jdbc.queryForObject("select id from " + S
          + "relationship_pairs where account_low=? and account_high=?", UUID.class, pair.low(), pair.high());
      Request previous = request(operation);
      if (previous != null) {
        if (!previous.pair().equals(pair) || !actor.userId().equals(previous.sender())) {
          throw ContactsFailure.NOT_FOUND.error();
        }
        return new Receipt(previous.id(), previous.status());
      }
      if (Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from " + S
          + "friendships where pair_id=? and active)", Boolean.class, pairId))) {
        throw ContactsFailure.CONFLICT.error();
      }
      int count = jdbc.update("insert into " + S
          + "friend_requests(id,pair_id,requester_is_low) values (?,?,?) on conflict do nothing",
          operation, pairId, actor.userId().equals(pair.low()));
      if (count != 1) {
        // Same-pair duplicate can be signalled without revealing a different pair's operation ID.
        if (Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from " + S
            + "friend_requests where pair_id=? and status='PENDING')", Boolean.class, pairId))) {
          throw ContactsFailure.CONFLICT.error();
        }
        throw ContactsFailure.NOT_FOUND.error();
      }
      return new Receipt(operation, "PENDING");
    });
  }

  List<Invitation> inbox(VerifiedCaller actor) {
    return run(() -> {
      UUID user = actor.userId();
      var candidates = jdbc.query(REQUEST_SQL + """
          where r.status='PENDING' and
            ((r.requester_is_low and p.account_high=?) or (not r.requester_is_low and p.account_low=?))
          order by r.created_at desc,r.id
          """, ContactsService::request, user, user);
      lock(actor, candidates.stream().map(Request::pair).toList());
      return candidates.stream().map(row -> request(row.id()))
          .filter(row -> row != null && row.status().equals("PENDING") && user.equals(row.recipient())
              && usable(actor, row.pair()))
          .map(row -> new Invitation(row.id(), user, person(row.sender()))).toList();
    });
  }

  Receipt resolve(VerifiedCaller actor, UUID id, boolean accept) {
    return run(() -> {
      Request found = request(id);
      if (found == null || !actor.userId().equals(found.recipient())) {
        lockSession(actor);
        throw ContactsFailure.NOT_FOUND.error();
      }
      lock(actor, List.of(found.pair()));
      Request current = request(id);
      if (current == null || !actor.userId().equals(current.recipient()) || !usable(actor, current.pair())) {
        throw ContactsFailure.NOT_FOUND.error();
      }
      String terminal = accept ? "ACCEPTED" : "REJECTED";
      if (current.status().equals(terminal)) return new Receipt(id, terminal);
      if (!current.status().equals("PENDING")) throw ContactsFailure.CONFLICT.error();
      if (accept) {
        if (!writer.acceptFriendRequest(current.pair(), actor.userId(), id)) {
          throw ContactsFailure.NOT_FOUND.error();
        }
      } else if (jdbc.update("update " + S + """
          friend_requests set status='REJECTED',resolved_at=statement_timestamp()
          where id=? and status='PENDING'
          """, id) != 1) {
        throw ContactsFailure.NOT_FOUND.error();
      }
      return new Receipt(id, terminal);
    });
  }

  List<Person> friends(VerifiedCaller actor) {
    return run(() -> {
      UUID user = actor.userId();
      var rows = jdbc.query("""
          select p.id,p.account_low,p.account_high
            from nexa_relationship_candidate.relationship_pairs p
            join nexa_relationship_candidate.friendships f on f.pair_id=p.id and f.active
           where p.account_low=? or p.account_high=? order by p.id
          """, (rs, index) -> new PairRow(rs.getObject(1, UUID.class), pairOfRow(rs, 2)), user, user);
      lock(actor, rows.stream().map(PairRow::pair).toList());
      return rows.stream().filter(row -> usable(actor, row.pair()) && Boolean.TRUE.equals(jdbc.queryForObject(
          "select exists(select 1 from " + S + "friendships where pair_id=? and active)", Boolean.class, row.id())))
           .map(row -> {
            var person=person(user.equals(row.pair().low()) ? row.pair().high() : row.pair().low());
            return PeerAvatar.optedIn() ? new Person(person.id(),person.displayName(),reference(user,row.pair())) : person;
          }).toList();
    });
  }

  private String reference(UUID viewer,AccountPair pair) {
    var query=new RelationshipAuthority.Query(pair,RelationshipAuthority.Purpose.METADATA,null,null);
    return reader.read(viewer,query).filter(f -> f.activeFriendship() && f.grant()!=null
        && FencedRelationshipAuthority.evaluate(query,f).verdict()==RelationshipAuthority.Verdict.ALLOWED)
        .map(f -> PeerAvatar.reference(jdbc,viewer,f.grant().id())).orElse(null);
  }

  record Image(String mime,byte[] bytes) {}
  Image avatar(VerifiedCaller actor,String ref) {
    return run(() -> {
      var id=PeerAvatar.locator(ref);
      var peer=jdbc.query("select user_id from nexa_auth_candidate.private_avatars where avatar_id=?",
          (rs,i)->rs.getObject(1,UUID.class),id).stream().findFirst().orElseThrow(ContactsFailure.NOT_FOUND::error);
      if(peer.equals(actor.userId())) throw ContactsFailure.NOT_FOUND.error();
      var pair=pair(actor.userId(),peer);
      lock(actor,List.of(pair));
      if(!ref.equals(reference(actor.userId(),pair))) throw ContactsFailure.NOT_FOUND.error();
      var image=jdbc.query("""
          select content_type,payload from nexa_auth_candidate.private_avatars
          where user_id=? and avatar_id=? for share
          """,(rs,i)->new Image(rs.getString(1),rs.getBytes(2)),peer,id)
          .stream().findFirst().orElseThrow(ContactsFailure.NOT_FOUND::error);
      lockSession(actor);
      return image;
    });
  }

  private void lock(VerifiedCaller actor, List<AccountPair> pairs) {
    fence.lock(pairs);
    lockSession(actor);
    // Lock the complete set in canonical PostgreSQL UUID order before individual reads.
    reader.lockAccounts(pairs);
  }

  void verifyQrViewer(VerifiedCaller actor, UUID peer) {
    if (actor.userId().equals(peer)) throw ContactsFailure.NOT_FOUND.error();
    var pair = pair(actor.userId(), peer);
    lock(actor, List.of(pair));
    discover(actor, pair);
  }

  private void lockSession(VerifiedCaller actor) {
    if (!actor.withinTokenLifetime() || !sessions.lockCurrentSession(actor.userId(), actor.sessionId()) || !actor.withinTokenLifetime()) {
      throw ContactsFailure.UNAUTHENTICATED.error();
    }
  }

  private void discover(VerifiedCaller actor, AccountPair pair) {
    var verdict = authority.decide(actor, new RelationshipAuthority.Query(
        pair, RelationshipAuthority.Purpose.DISCOVER, null, null)).verdict();
    if (verdict == RelationshipAuthority.Verdict.UNAVAILABLE) throw ContactsFailure.UNAVAILABLE.error();
    if (verdict != RelationshipAuthority.Verdict.ALLOWED) throw ContactsFailure.NOT_FOUND.error();
  }

  private boolean usable(VerifiedCaller actor, AccountPair pair) {
    return reader.read(actor.userId(), new RelationshipAuthority.Query(
        pair, RelationshipAuthority.Purpose.DISCOVER, null, null))
        .map(facts -> RelationshipPrivacy.mayInteractDirect(facts.pair(), true)).orElse(false);
  }

  private Person person(UUID uuid) {
    return jdbc.queryForObject("""
        select user_id,coalesce(nullif(btrim(display_name),''),'NEXA Chat')
          from nexa_auth_candidate.accounts where user_id=?
        """, (rs, index) -> new Person(rs.getObject(1, UUID.class), rs.getString(2)), uuid);
  }

  private static final String REQUEST_SQL = """
      select r.id,r.pair_id,p.account_low,p.account_high,r.requester_is_low,r.status
        from nexa_relationship_candidate.friend_requests r
        join nexa_relationship_candidate.relationship_pairs p on p.id=r.pair_id
      """;

  private Request request(UUID id) {
    return jdbc.query(REQUEST_SQL + " where r.id=?", ContactsService::request, id)
        .stream().findFirst().orElse(null);
  }

  private static Request request(java.sql.ResultSet rs, int index) throws java.sql.SQLException {
    return new Request(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), pairOfRow(rs, 3),
        rs.getBoolean(5), rs.getString(6));
  }

  private static AccountPair pairOfRow(java.sql.ResultSet rs, int column) throws java.sql.SQLException {
    return new AccountPair(rs.getObject(column, UUID.class), rs.getObject(column + 1, UUID.class));
  }

  private static AccountPair pair(UUID a, UUID b) {
    return a.toString().compareTo(b.toString()) < 0 ? new AccountPair(a, b) : new AccountPair(b, a);
  }

  private <T> T run(Supplier<T> work) {
    try {
      return transaction.execute(status -> {
        jdbc.execute("set local lock_timeout = '8s'");
        return work.get();
      });
    } catch (DataAccessException | TransactionException unavailable) {
      throw ContactsFailure.UNAVAILABLE.error();
    }
  }
}
