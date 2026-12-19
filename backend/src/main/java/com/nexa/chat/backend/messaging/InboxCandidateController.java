package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRestErrors.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.nexa.chat.backend.groups.GroupMessageMembershipFence;
import com.nexa.chat.backend.groups.GroupProblem;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

/** Discovery is session scoped. Only the isolated combined test profile can register these routes. */
@RestController
@Profile({"direct-disposable-test","serving-candidate"})
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
    name = "nexa.premium.discovery.enabled", havingValue = "true")
final class InboxCandidateController {
  private final InboxHost host;
  private final JdbcTemplate database;
  private final TransactionTemplate tx;
  private final TransactionSessionFence sessions;
  private final Map<String,Boolean> capabilities;

  InboxCandidateController(JdbcTemplate jdbc, PlatformTransactionManager manager,
      TransactionSessionFence sessions, GroupMessageMembershipFence groups, Environment env) {
    this.sessions = sessions;
    database = jdbc;
    tx = new TransactionTemplate(manager);
    capabilities = capabilities(env);
    if (capabilities.get("inbox.v1")) {
      byte[] key = Base64.getDecoder().decode(env.getRequiredProperty("nexa.premium.inbox.cursor-key"));
      if (key.length != 32) throw new IllegalStateException("Invalid Inbox key length");
      host = new InboxHost(jdbc, manager, sessions, groups, Clock.systemUTC(),
          new SecretKeySpec(key, "HmacSHA256"), Duration.ofSeconds(300),env.acceptsProfiles(org.springframework.core.env.Profiles.of("direct-disposable-test")) && enabled(env,"premium.lab") && env.getProperty("nexa.premium.lab.canonical",Boolean.class,false));
    } else {
      host = null;
    }
  }

  static Map<String,Boolean> capabilities(Environment env) {
    boolean inbox = enabled(env, "premium.inbox");
    boolean read = enabled(env, "premium.read-cursor");
    boolean receipt = enabled(env, "premium.read-receipt");
    if (receipt) throw new IllegalStateException("Receipt transport unavailable");
    if (read && !inbox) throw new IllegalStateException("Progress requires Inbox");
    if (inbox) {
      for (String dependency : List.of("auth.postgres-candidate", "privacy.postgres-candidate",
          "groups.postgres-directory-candidate", "groups.membership-period-candidate",
          "messaging.group-candidate", "messaging.group-history-candidate", "messaging.direct-rest")) {
        if (!enabled(env, dependency)) throw new IllegalStateException("Missing " + dependency);
      }
    }
    var flags = new java.util.HashMap<>(Map.of("inbox.v1", inbox, "read-cursor.v1", read, "read-receipt.v1", receipt));
    if (enabled(env,"v4.sessions")) flags.put("session-management.v1", true);
    if (inbox && enabled(env,"v4.archive")) flags.put("chat-archive.v1", true);
    if (inbox && enabled(env,"v4.work")) flags.put("work-classification.v1", true);
    return Map.copyOf(flags);
  }

  private static boolean enabled(Environment env, String path) {
    return env.getProperty("nexa." + path + ".enabled", Boolean.class, false);
  }

  @GetMapping("/api/v1/users/me/sessions")
  ResponseEntity<?> inventory(Authentication auth) {
    return manage(auth, null);
  }

  @DeleteMapping("/api/v1/users/me/sessions/{id}")
  ResponseEntity<?> revoke(Authentication auth, @PathVariable UUID id) {
    return manage(auth, id);
  }

  private ResponseEntity<?> manage(Authentication auth, UUID target) {
    if (!capabilities.containsKey("session-management.v1")) return NOT_FOUND.response();
    var actor = DirectVerifiedPrincipal.from(auth).ownerCaller();
    return tx.execute(status -> {
      UUID user = actor.userId();
      database.queryForList("select user_id from nexa_auth_candidate.accounts where user_id=? for update", user);
      if (!sessions.lockCurrentSession(user, actor.sessionId()) || !actor.withinTokenLifetime())
        return UNAUTHENTICATED.response();
      if (target != null) {
        int owned = database.update("""
            update nexa_auth_candidate.sessions set revoked_at=coalesce(revoked_at,clock_timestamp())
            where user_id=? and id=?
            """, user, target);
        if (owned == 0) return NOT_FOUND.response();
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
      }
      var items = database.query("""
          select id,created_at from nexa_auth_candidate.sessions
          where user_id=? and revoked_at is null and absolute_expires_at>clock_timestamp()
          order by created_at desc,id
          """, (rs,i) -> Map.of("id",rs.getObject(1),"current",actor.sessionId().equals(rs.getObject(1)),
              "createdAt",rs.getTimestamp(2).toInstant(),"state","ACTIVE"), user);
      return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("items",items));
    });
  }

  @GetMapping("/api/v1/users/me/{domain:archive|work-classification}")
  ResponseEntity<?> snapshot(Authentication auth, @PathVariable String domain) {
    boolean work = domain.equals("work-classification");
    if (!capabilities.containsKey(work ? "work-classification.v1" : "chat-archive.v1")) return NOT_FOUND.response();
    return host.admitted(auth, InboxPages.Filter.ALL, (actor, scopes) -> {
      var prefs = new Preferences(database,actor.userId(),work ? "work" : "archived");
      var selected = prefs.selected();
      var ids = scopes.stream().filter(s -> selected.contains(new Preferences.Key(s.conversation(),s.lineage())))
          .map(InboxProjection.Scope::conversation).sorted().toList();
      return ResponseEntity.ok().cacheControl(CacheControl.noStore())
          .body(Map.of("revision",prefs.revision(),"conversations",ids));
    });
  }

  @PutMapping("/api/v1/users/me/{domain:archive|work-classification}/{conversation}")
  ResponseEntity<?> classify(Authentication auth, @PathVariable String domain, @PathVariable UUID conversation,
      @RequestBody com.fasterxml.jackson.databind.JsonNode body) {
    boolean work = domain.equals("work-classification");
    if (!capabilities.containsKey(work ? "work-classification.v1" : "chat-archive.v1")) return NOT_FOUND.response();
    String kind = work ? "work" : "archived";
    var rev = body.path("expectedRevision");
    if (body.size()!=4 || !body.path(kind).isBoolean() || !rev.isIntegralNumber()
        || !rev.canConvertToLong() || rev.longValue()<0) return INVALID_REQUEST.response();
    UUID operation = uuid(body.path("operationId").asText());
    UUID authority = uuid(body.path("authorityId").asText());
    boolean desired = body.path(kind).booleanValue();
    return host.admitted(auth,InboxPages.Filter.ALL,(actor,scopes) -> {
      if (scopes.stream().noneMatch(s -> conversation.equals(s.conversation()) && authority.equals(s.lineage())))
        throw NOT_FOUND.failure();
      long result = new Preferences(database,actor.userId(),kind).apply(operation,
          new Preferences.Change(kind,conversation,authority,desired,rev.longValue()));
      return ResponseEntity.ok().cacheControl(CacheControl.noStore())
          .body(Map.of("conversationId",conversation,kind,desired,"revision",result));
    });
  }

  private static UUID uuid(String value) {
    try {
      var parsed = UUID.fromString(value);
      if (parsed.toString().equalsIgnoreCase(value)) return parsed;
    } catch (IllegalArgumentException ignored) { }
    throw INVALID_REQUEST.failure();
  }

  @ExceptionHandler(DirectMessagingService.Rejected.class)
  ResponseEntity<?> rejected(DirectMessagingService.Rejected failure) {
    return switch (failure.failure()) {
      case UNAUTHENTICATED -> UNAUTHENTICATED.response();
      case DENIED -> NOT_FOUND.response();
      default -> AUTHORITY_UNAVAILABLE.response();
    };
  }

  InboxHost host() { return host; }

  @GetMapping("/api/v1/capabilities")
  ResponseEntity<?> discovery(Authentication auth, @RequestParam MultiValueMap<String,String> query) {
    if (!query.isEmpty()) return INVALID_REQUEST.response();
    var actor = DirectVerifiedPrincipal.from(auth).ownerCaller();
    return tx.execute(status -> {
      if (capabilities.get("read-cursor.v1"))
        database.queryForList("select c.revision, r.kind, e.event_id from premium_read_cursor c, "
            + "premium_recipient_receipt r, premium_invalidation e where false");
      return actor.withinTokenLifetime() &&
        sessions.lockCurrentSession(actor.userId(), actor.sessionId())
        ? ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("capabilities", capabilities))
        : UNAUTHENTICATED.response();
    });
  }

  @GetMapping("/api/v1/inbox")
  ResponseEntity<?> inbox(Authentication auth, @RequestParam MultiValueMap<String,String> query) {
    if (host == null) return NOT_FOUND.response();
    if (!Set.of("filter", "limit", "cursor", "archived").containsAll(query.keySet())
        || query.values().stream().anyMatch(values -> values.size() != 1)) return INVALID_REQUEST.response();
    String limit = query.getFirst("limit");
    if (limit != null && !limit.matches("[1-9][0-9]?|100")) return INVALID_REQUEST.response();
    String filter = query.getFirst("filter");
    boolean progress = capabilities.get("read-cursor.v1");
    if (filter != null && !Set.of("ALL", "GROUP").contains(filter)
        && !(progress && "UNREAD".equals(filter))) return INVALID_REQUEST.response();
    try {
      var selected = filter == null ? InboxPages.Filter.ALL : InboxPages.Filter.valueOf(filter);
      int size = limit == null ? 20 : Integer.parseInt(limit);
      String token = query.getFirst("cursor");
      String archive = query.getFirst("archived");
      if (archive != null && (!capabilities.containsKey("chat-archive.v1")
          || !Set.of("true","false").contains(archive))) return INVALID_REQUEST.response();
      var result = host.page(auth,selected,size,token,progress,archive == null ? null : Boolean.valueOf(archive));
      return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
          new Page(result.items().stream().map(Item::from).toList(), result.next(), result.revision()));
    } catch (InboxPages.CursorFailure bad) {
      return bad.error.response();
    } catch (DirectMessagingService.Rejected rejected) {
      return switch (rejected.failure()) {
        case UNAUTHENTICATED -> UNAUTHENTICATED.response();
        case DENIED -> NOT_FOUND.response();
        default -> AUTHORITY_UNAVAILABLE.response();
      };
    } catch (GroupProblem rejected) {
      return switch (rejected.status) {
        case 401 -> UNAUTHENTICATED.response();
        case 404 -> MEMBERSHIP_CHANGED.response();
        default -> AUTHORITY_UNAVAILABLE.response();
      };
    }
  }

  @ExceptionHandler(DirectRestErrors.Failure.class)
  ResponseEntity<?> principalFailure(DirectRestErrors.Failure error) { return error.error().response(); }

  @ExceptionHandler({org.springframework.dao.DataAccessException.class,
      org.springframework.transaction.TransactionException.class})
  ResponseEntity<?> unavailable() { return AUTHORITY_UNAVAILABLE.response(); }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  record Page(List<Item> items, String nextCursor, String snapshotRevision) {}

  @JsonInclude(JsonInclude.Include.ALWAYS)
  record Preview(UUID id, String sequence, boolean own, String senderDisplayName, String kind, String excerpt) {}

  @JsonInclude(JsonInclude.Include.ALWAYS)
  record Item(UUID conversationId, String type, @org.springframework.lang.Nullable String title, String avatarRef, Instant visibleUpdatedAt,
              String revision, String visibilityRevision, UUID directAuthorityId, UUID membershipPeriod,
              Preview lastVisibleMessage, Integer unreadCount, String readThrough) {
    static Item from(InboxHost.Item row) {
      var message = row.preview();
      boolean direct = row.type().equals("DIRECT");
      return new Item(row.conversation(), row.type(), row.title(), row.avatarRef(), row.updatedAt(),
          Long.toString(message == null ? 0 : message.sequence()), Long.toString(row.visibilityRevision()),
          direct ? row.lineage() : null, direct ? null : row.lineage(), message == null ? null :
          new Preview(message.id(), Long.toString(message.sequence()), message.own(), null,
              message.kind(), message.excerpt()), row.unreadCount() == null || row.unreadCount() > Integer.MAX_VALUE ? null : row.unreadCount().intValue(),
              row.readThrough() == null ? null : row.readThrough().toString());
    }
  }
}
