package com.nexa.chat.backend.auth;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.security.TransactionSessionFence;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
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
  private final JdbcTemplate db;
  private final TransactionTemplate tx;
  private final TransactionSessionFence sessions;
  private final PostgresAuthStore profiles;
  private static final ObjectReader JSON = new ObjectMapper().reader()
      .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
      .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  UserApi(JdbcTemplate db, PlatformTransactionManager manager, TransactionSessionFence sessions,
      PostgresAuthStore profiles) {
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

  @PostMapping("/avatar")
  ResponseEntity<?> upload(Authentication auth, HttpServletRequest request) throws Exception {
    if (!Objects.toString(request.getContentType(),"").toLowerCase(Locale.ROOT).startsWith("multipart/form-data;"))
      throw new Failure(415,"UNSUPPORTED_MEDIA_TYPE");
    var parts = request.getParts();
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
