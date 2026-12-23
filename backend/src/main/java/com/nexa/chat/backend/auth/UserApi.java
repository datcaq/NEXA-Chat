package com.nexa.chat.backend.auth;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.security.TransactionSessionFence;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.privacy.PostgresRelationshipWriter;
import com.nexa.chat.backend.privacy.RelationshipAuthority;
import org.springframework.context.ApplicationEventPublisher;
import java.util.*;
import java.util.function.Function;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/users/me")
@ConditionalOnProperty(name = {"nexa.user-api.enabled", "nexa.auth.postgres-candidate.enabled"},
    havingValue = "true")
final class UserApi {
  private final RelationshipAuthority authority;
  private final PostgresRelationshipWriter writer;
  private final ApplicationEventPublisher events;
  private final JdbcTemplate db;
  private final TransactionTemplate tx;
  private final TransactionSessionFence sessions;
  private final PostgresAuthStore profiles;
  private static final ObjectReader JSON = new ObjectMapper().reader()
      .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
      .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  UserApi(JdbcTemplate db, PlatformTransactionManager manager, TransactionSessionFence sessions,
      PostgresAuthStore profiles, PostgresRelationshipWriter writer, ApplicationEventPublisher events,
      RelationshipAuthority authority) {
    this.authority = authority;
    this.writer = writer;
    this.events = events;
    this.db = db;
    this.tx = new TransactionTemplate(manager);
    tx.setTimeout(12);
    this.sessions = sessions;
    this.profiles = profiles;
  }

  static final class Failure extends RuntimeException {
    final int status;
    Failure(int status, String code) { super(code); this.status = status; }
  }

  static Failure invalid() { return new Failure(400, "INVALID_REQUEST"); }

  @ExceptionHandler(Exception.class)
  ResponseEntity<?> error(Exception error) {
    Failure failure = error instanceof Failure f ? f : new Failure(503, "AUTHORITY_UNAVAILABLE");
    return ResponseEntity.status(failure.status).cacheControl(CacheControl.noStore())
        .body(Map.of("code", failure.getMessage(), "message", "Request could not be completed",
            "requestId", UUID.randomUUID()));
  }

  private static JsonNode patch(HttpServletRequest request, Set<String> allowed) {
    if (!"application/json".equalsIgnoreCase(Objects.toString(request.getContentType(), "")
        .split(";", 2)[0].trim())) throw new Failure(415, "UNSUPPORTED_MEDIA_TYPE");
    try {
      byte[] body = request.getInputStream().readNBytes(16385);
      if (body.length > 16384) throw new Failure(413, "PAYLOAD_TOO_LARGE");
      JsonNode node = JSON.readTree(body);
      if (node == null || !node.isObject() || node.size() < 2) throw invalid();
      node.fieldNames().forEachRemaining(key -> {
        if (!key.equals("expectedVersion") && !allowed.contains(key)) throw invalid();
      });
      JsonNode version = node.path("expectedVersion");
      if (!version.isIntegralNumber() || !version.canConvertToLong() || version.longValue() < 0)
        throw invalid();
      return node;
    } catch (IOException malformed) { throw invalid(); }
  }

  private static String text(JsonNode value, int limit, boolean name) {
    if (!value.isTextual()) throw invalid();
    var s = name ? value.textValue().strip() : value.textValue();
    if ((name && s.isBlank()) || s.codePointCount(0, s.length()) > limit ||
        s.codePoints().anyMatch(c -> c == 0 || Character.getType(c) == Character.SURROGATE
            || name && Character.isISOControl(c))) throw invalid();
    return s;
  }

  private static VerifiedCaller actor(Authentication auth) {
    var caller = VerifiedCaller.fromAuthentication(auth);
    if (caller == null) throw new Failure(401, "UNAUTHENTICATED");
    return caller;
  }

  private void fence(VerifiedCaller caller) {
    if (!sessions.lockCurrentSession(caller.userId(), caller.sessionId()) || !caller.withinTokenLifetime())
      throw new Failure(401, "UNAUTHENTICATED");
  }

  private <T> ResponseEntity<T> own(Authentication auth, Function<UUID,T> work) {
    var caller = actor(auth);
    T value = tx.execute(status -> {
      fence(caller);
      return work.apply(caller.userId());
    });
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
  }

  @RequestMapping(path="/blocks/{peer}", method={RequestMethod.GET,RequestMethod.PUT,RequestMethod.DELETE})
  ResponseEntity<?> block(Authentication auth, @PathVariable String peer, HttpServletRequest request)
      throws IOException {
    var caller = actor(auth);
    UUID id = caller.userId();
    UUID other;
    try { other = UUID.fromString(peer); } catch (IllegalArgumentException bad) { throw invalid(); }
    if (!peer.equals(other.toString()) || other.equals(id) || request.getInputStream().read() != -1
        || request.getQueryString() != null) throw invalid();
    boolean low = id.toString().compareTo(peer) < 0;
    AccountPair pair = low ? new AccountPair(id,other) : new AccountPair(other,id);
    boolean read = request.getMethod().equals("GET") || request.getMethod().equals("HEAD");
    boolean put = request.getMethod().equals("PUT");
    boolean blocked = Boolean.TRUE.equals(tx.execute(status -> {
      db.execute("set local lock_timeout='8s'");
      writer.lockPair(pair);
      fence(caller);
      if (read) return db.queryForObject("""
          SELECT EXISTS(SELECT FROM nexa_relationship_candidate.relationship_pairs p
            JOIN nexa_relationship_candidate.user_blocks b ON b.pair_id=p.id
            WHERE p.account_low=? AND p.account_high=? AND b.actor_is_low=?)
          """, Boolean.class, pair.low(),pair.high(),low);
      if (put) {
        // A guessed UUID followed by GET must not distinguish hidden strangers from absent peers.
        boolean known = Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT FROM nexa_relationship_candidate.relationship_pairs
                          WHERE account_low=? AND account_high=?)
            """, Boolean.class,pair.low(),pair.high()));
        if (!known) {
          var verdict = authority.decide(caller, new RelationshipAuthority.Query(
              pair, RelationshipAuthority.Purpose.DISCOVER, null, null)).verdict();
          if (verdict == RelationshipAuthority.Verdict.UNAVAILABLE)
            throw new Failure(503,"AUTHORITY_UNAVAILABLE");
          if (verdict != RelationshipAuthority.Verdict.ALLOWED) throw new Failure(404,"NOT_FOUND");
        }
        writer.block(pair,id);
        db.query("SELECT conversation_id FROM public.direct_pairs WHERE account_low=? AND account_high=?",
            (rs,n) -> rs.getObject(1,UUID.class),pair.low(),pair.high())
            .forEach(key -> events.publishEvent(new PostgresRelationshipWriter.DirectBlocked(key)));
      } else writer.unblock(pair,id);
      return false;
    }));
    if (read) return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("blocked",blocked));
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  record Privacy(boolean discoverable,long version) {}

  private Privacy settings(UUID id) {
    return db.query("""
        SELECT discoverable, version FROM nexa_relationship_candidate.user_discovery_settings
        WHERE user_id=?
        """,(rs,n) -> new Privacy(rs.getBoolean(1),rs.getLong(2)),id)
        .stream().findFirst().orElse(new Privacy(false,0));
  }

  @GetMapping("/privacy")
  ResponseEntity<?> privacy(Authentication auth) {
    return own(auth,this::settings);
  }

  @PatchMapping("/privacy")
  ResponseEntity<?> privacy(Authentication auth, HttpServletRequest request) {
    var body = patch(request, Set.of("discoverable"));
    if (!body.path("discoverable").isBoolean()) throw invalid();
    long expected = body.get("expectedVersion").longValue();
    return own(auth,id -> {
      // DISCOVER readers take FOR SHARE on the same eligibility row.
      if (db.queryForList("""
          SELECT user_id FROM nexa_relationship_candidate.account_eligibility
          WHERE user_id=? FOR UPDATE
          """,UUID.class,id).isEmpty()) throw new Failure(503,"AUTHORITY_UNAVAILABLE");
      db.update("""
          INSERT INTO nexa_relationship_candidate.user_discovery_settings(user_id,discoverable)
          VALUES (?,false) ON CONFLICT (user_id) DO NOTHING
          """,id);
      if (db.update("""
          UPDATE nexa_relationship_candidate.user_discovery_settings
          SET discoverable=?, version=version+1,updated_at=statement_timestamp()
          WHERE user_id=? AND version=?
          """,body.get("discoverable").booleanValue(),id,expected) != 1)
        throw new Failure(409,"PRIVACY_VERSION_CONFLICT");
      return settings(id);
    });
  }

  static Failure multipartFailure(Exception failure) {
    Throwable cause=failure;
    for (int depth=0; cause!=null && depth<16; depth++,cause=cause.getCause()) {
      String type=cause.getClass().getSimpleName();
      if (cause instanceof org.springframework.web.multipart.MaxUploadSizeExceededException
          || type.equals("SizeLimitExceededException") || type.equals("FileSizeLimitExceededException"))
        return new Failure(413,"PAYLOAD_TOO_LARGE");
      if (type.equals("MalformedStreamException") || type.equals("InvalidContentTypeException"))
        return invalid();
    }
    if (failure instanceof jakarta.servlet.ServletException && failure.getCause()==null) return invalid();
    return new Failure(503,"AUTHORITY_UNAVAILABLE");
  }

  @PostMapping("/avatar")
  ResponseEntity<?> upload(Authentication auth, HttpServletRequest request) throws Exception {
    if (!Objects.toString(request.getContentType(),"").toLowerCase(Locale.ROOT).startsWith("multipart/form-data;"))
      throw new Failure(415,"UNSUPPORTED_MEDIA_TYPE");
    if (request.getContentLengthLong() > 4L*1024*1024)
      throw new Failure(413,"PAYLOAD_TOO_LARGE");
    Collection<jakarta.servlet.http.Part> parts;
    try {
      parts = request.getParts();
    } catch (IllegalStateException | jakarta.servlet.ServletException | IOException failure) {
      throw multipartFailure(failure);
    }
    var version = request.getPart("version");
    var file = request.getPart("file");
    if (parts.size() != 2 || version == null || file == null || version.getSize() > 19) throw invalid();
    long expected;
    try (var in = version.getInputStream()) {
      String value = new String(in.readNBytes(20), java.nio.charset.StandardCharsets.US_ASCII);
      if (!value.matches("0|[1-9][0-9]{0,18}")) throw invalid();
      expected = Long.parseLong(value);
    } catch (NumberFormatException bad) { throw invalid(); }
    var image = AvatarImage.read(file);
    return own(auth, id -> {
      if (db.update("""
          UPDATE nexa_auth_candidate.accounts SET profile_version=profile_version+1,
              avatar_url='/api/v1/users/me/avatar'
          WHERE user_id=? AND enabled AND profile_version=?
          """, id, expected) != 1) throw new Failure(409,"PROFILE_VERSION_CONFLICT");
      db.update("""
          INSERT INTO nexa_auth_candidate.private_avatars
            (user_id,avatar_id,content_type,width,height,revision,payload)
          VALUES (?,?,?,?,?,?,?) ON CONFLICT (user_id) DO UPDATE SET
            avatar_id=excluded.avatar_id,content_type=excluded.content_type,width=excluded.width,
            height=excluded.height,revision=excluded.revision,payload=excluded.payload,
            updated_at=statement_timestamp()
          """, id, UUID.randomUUID(), image.type(), image.width(), image.height(), expected+1, image.bytes());
      return profiles.profile(id).orElseThrow();
    });
  }

  @GetMapping("/avatar")
  ResponseEntity<?> readAvatar(Authentication auth) {
    var caller = actor(auth);
    return tx.execute(status -> {
      fence(caller);
      return db.query("""
          SELECT content_type,payload FROM nexa_auth_candidate.private_avatars WHERE user_id=?
          """, (rs,row) -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
          .contentType(MediaType.parseMediaType(rs.getString(1))).body(rs.getBytes(2)),caller.userId())
          .stream().findFirst().orElseThrow(() -> new Failure(404,"NOT_FOUND"));
    });
  }

  @PatchMapping
  ResponseEntity<?> profile(Authentication auth, HttpServletRequest request) {
    var body = patch(request, Set.of("displayName", "bio"));
    var name = body.has("displayName") ? text(body.get("displayName"), 80, true) : null;
    var bio = body.hasNonNull("bio") ? text(body.get("bio"), 500, false) : null;
    return own(auth, id -> {
      int changed = db.update("""
          UPDATE nexa_auth_candidate.accounts SET display_name=coalesce(?,display_name),
              bio=CASE WHEN ? THEN ? ELSE bio END, profile_version=profile_version+1
          WHERE user_id=? AND enabled AND profile_version=?
          """, name, body.has("bio"), bio, id, body.get("expectedVersion").longValue());
      if (changed != 1) throw new Failure(409, "PROFILE_VERSION_CONFLICT");
      return profiles.profile(id).orElseThrow();
    });
  }
}
