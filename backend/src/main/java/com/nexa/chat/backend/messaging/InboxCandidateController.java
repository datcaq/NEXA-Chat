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
    var registry = new java.util.HashMap<>(capabilities(env));
    if (enabled(env,"v4.group-sender")) {
      if (!registry.containsKey("premium-wss.v1") || !env.getProperty("nexa.package2.isolated",Boolean.class,false) ||
          !env.matchesProfiles("serving-candidate & !direct-disposable-test & !prod & !production"))
        throw new IllegalStateException("GROUP sender requires isolated serving");
      registry.put("group-inbox-sender.v1",true);
    }
    capabilities = Map.copyOf(registry);
    if (capabilities.get("inbox.v1")) {
      byte[] key = Base64.getDecoder().decode(env.getRequiredProperty("nexa.premium.inbox.cursor-key"));
      if (key.length != 32) throw new IllegalStateException("Invalid Inbox key length");
      host = new InboxHost(jdbc, manager, sessions, groups, Clock.systemUTC(),
          new SecretKeySpec(key, "HmacSHA256"), Duration.ofSeconds(300),env.acceptsProfiles(org.springframework.core.env.Profiles.of("direct-disposable-test")) && enabled(env,"premium.lab") && env.getProperty("nexa.premium.lab.canonical",Boolean.class,false) || capabilities.containsKey("premium-wss.v1"),
          capabilities.containsKey("group-inbox-sender.v1"));
    } else {
      host = null;
    }
  }

  static Map<String,Boolean> capabilities(Environment env) {
    boolean inbox = enabled(env, "premium.inbox");
    boolean read = enabled(env, "premium.read-cursor");
    // Public discovery must never silently accept an activation with no registered transport.
    // Disposable lab switches use the distinct premium.lab namespace.
    boolean receipts = enabled(env,"premium.read-receipt");
    if (receipts && (!read || !env.matchesProfiles("serving-candidate & !direct-disposable-test & !prod & !production")))
      throw new IllegalStateException("Receipt transport requires isolated serving progress");
    for (String key : List.of("premium-wss", "reply", "reaction",
        "group-media", "voice", "location", "canonical-timeline")) {
      if (enabled(env, "premium." + key)) throw new IllegalStateException("Transport unavailable: " + key);
    }
    if (read && !inbox) throw new IllegalStateException("Progress requires Inbox");
    if (inbox) {
      for (String dependency : List.of("auth.postgres-candidate", "privacy.postgres-candidate",
          "groups.postgres-directory-candidate", "groups.membership-period-candidate",
          "messaging.group-candidate", "messaging.group-history-candidate", "messaging.direct-rest")) {
        if (!enabled(env, dependency)) throw new IllegalStateException("Missing " + dependency);
      }
    }
    var flags = new java.util.HashMap<>(Map.of("inbox.v1", inbox, "read-cursor.v1", read, "read-receipt.v1", receipts));
    if (enabled(env,"v4.sessions")) flags.put("session-management.v1", true);
    if (inbox && enabled(env,"v4.archive")) flags.put("chat-archive.v1", true);
    if (inbox && enabled(env,"v4.work")) flags.put("work-classification.v1", true);
    if (read && flags.containsKey("chat-archive.v1") && enabled(env,"v4.badge"))
      flags.put("global-unread.v1", true);
    if (flags.containsKey("session-management.v1") && enabled(env,"v4.password"))
      flags.put("password-change.v1", true);
    if (enabled(env,"premium.serving")) {
      if (!receipts) throw new IllegalStateException("Serving scope required");
      flags.put("premium-wss.v1",true);
      if (env.acceptsProfiles(org.springframework.core.env.Profiles.of(
          "serving-candidate & !direct-disposable-test & !prod & !production"))) {
        if (enabled(env,"package2.qr") && env.getProperty("nexa.package2.isolated",Boolean.class,false))
          flags.put("personal-qr.v1",true);
        flags.put("reaction.v1",true);
        flags.put("voice.v1",true);
        flags.put("location.v1",true);
        flags.put("canonical-timeline.v1",true);
        flags.put("group-media.v1",true);
        flags.put("reply.v1",true);
      }
    }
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

  @JsonInclude(JsonInclude.Include.ALWAYS)
  record Badge(Long unreadCount) {}

  @GetMapping("/api/v1/inbox/global-unread")
  ResponseEntity<?> badge(Authentication auth) {
    if (!capabilities.containsKey("global-unread.v1")) return NOT_FOUND.response();
    try {
      return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Badge(host.globalUnread(auth)));
    } catch (GroupProblem failure) {
      return switch (failure.status) {
        case 401 -> UNAUTHENTICATED.response();
        case 404 -> MEMBERSHIP_CHANGED.response();
        default -> AUTHORITY_UNAVAILABLE.response();
      };
    }
  }

  private record Issued(String proof, Instant expiresAt) {
    @Override public String toString() { return "Issued[redacted]"; }
  }

  @PostMapping("/api/v1/auth/reauth")
  ResponseEntity<?> reauth(Authentication auth, jakarta.servlet.http.HttpServletRequest request) {
    return password(auth,request,true);
  }

  @PostMapping("/api/v1/users/me/password")
  ResponseEntity<?> passwordChange(Authentication auth, jakarta.servlet.http.HttpServletRequest request) {
    return password(auth,request,false);
  }

  private static ResponseEntity<?> authError(int status, String code, String message) {
    return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
        .body(Map.of("code",code,"message",message,"requestId",UUID.randomUUID()));
  }

  private static final com.fasterxml.jackson.databind.ObjectReader BODY =
      new com.fasterxml.jackson.databind.ObjectMapper()
          .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
          .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
          .readerFor(com.fasterxml.jackson.databind.JsonNode.class);

  private ResponseEntity<?> password(Authentication auth, jakarta.servlet.http.HttpServletRequest request, boolean issue) {
    if (!capabilities.containsKey("password-change.v1")) return NOT_FOUND.response();
    var invalid = authError(400,"INVALID_REQUEST","Invalid request");
    var actor = DirectVerifiedPrincipal.from(auth).ownerCaller();
    try {
      if (request.getQueryString()!=null || request.getContentType()==null ||
          !request.getContentType().split(";",2)[0].trim().equalsIgnoreCase("application/json")) return invalid;
      byte[] bytes = request.getInputStream().readNBytes(2049);
      if (bytes.length>2048) return invalid;
      com.fasterxml.jackson.databind.JsonNode body = BODY.readValue(bytes);
      if (body==null || !body.isObject() || body.size()!=2) return invalid;
      var result = new com.nexa.chat.backend.auth.PasswordProof(database,tx,sessions).execute(
          actor.userId(),actor.sessionId(),actor::withinTokenLifetime,issue,
          body.path(issue?"password":"newPassword").textValue(),body.path(issue?"purpose":"proof").textValue());
      return switch (result.status()) {
        case ISSUED -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(new Issued(result.proof(),result.expiresAt()));
        case CHANGED -> ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        case LIMITED -> authError(429,"RATE_LIMITED","Too many requests");
        case INVALID -> invalid;
        case RETIRED -> authError(401,"UNAUTHENTICATED","Authentication required");
        case REJECTED -> authError(401,"INVALID_CREDENTIALS","Invalid credentials");
      };
    } catch (java.io.IOException malformed) {
      return invalid;
    } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException failure) {
      return authError(503,"SERVICE_UNAVAILABLE","Service unavailable");
    }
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
          new Preview(message.id(), Long.toString(message.sequence()), message.own(),
              "GROUP".equals(row.type()) && !message.own() ? message.senderName() : null,
              message.kind(), message.excerpt()), row.unreadCount() == null || row.unreadCount() > Integer.MAX_VALUE ? null : row.unreadCount().intValue(),
              row.readThrough() == null ? null : row.readThrough().toString());
    }
  }
}
