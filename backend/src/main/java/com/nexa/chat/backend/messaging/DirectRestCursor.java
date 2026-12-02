package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRestErrors.*;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** R1 cursor format. Key lifecycle and provisioning belong to the host. */
final class DirectRestCursor {
  private static final byte VERSION = 1;
  private static final int HEADER_BYTES = 5;
  private static final int NONCE_BYTES = 12;
  private static final int TAG_BYTES = 16;
  private static final byte[] PURPOSE =
      "NEXA/DIRECT/REST/CURSOR".getBytes(StandardCharsets.US_ASCII);
  private static final ObjectMapper JSON = new ObjectMapper()
      .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
      .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  interface Keys {
    Key current();
    Optional<SecretKey> lookup(int unsignedKeyIdBits);
  }

  record Key(int unsignedKeyIdBits, SecretKey secret) {}

  record Scope(UUID actor, UUID session, int limit, UUID conversation) {
    Scope {
      Objects.requireNonNull(actor);
      Objects.requireNonNull(session);
      if (limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid limit");
    }

    String kind() { return conversation == null ? "LIST" : "HISTORY"; }
  }

  sealed interface Boundary permits ListBoundary, HistoryBoundary {}
  record ListBoundary(UUID after) implements Boundary {}
  record HistoryBoundary(long revision, long watermark, long before) implements Boundary {
    HistoryBoundary {
      if (revision < 0 || before < 1 || before > watermark) {
        throw new IllegalArgumentException("Invalid history boundary");
      }
    }

    void requireCurrentRevision(long current) {
      if (revision != current) throw MEMBERSHIP_CHANGED.failure();
    }
  }
  record Decoded(Boundary boundary, long expiry) {}

  private final Keys keys;
  private final Clock clock;
  private final SecureRandom random = new SecureRandom();

  DirectRestCursor(Keys keys, Clock clock) {
    this.keys = Objects.requireNonNull(keys);
    this.clock = Objects.requireNonNull(clock);
  }

  long firstExpiry() { return clock.instant().getEpochSecond() + 600; }

  String seal(Scope scope, Boundary boundary, long expiry) {
    var payload = JSON.createObjectNode().put("kind", scope.kind())
        .put("actorId", scope.actor().toString()).put("sessionId", scope.session().toString())
        .put("exp", expiry).put("limit", scope.limit());
    if (boundary instanceof ListBoundary list && scope.conversation() == null) {
      payload.put("afterConversationId", list.after().toString());
    } else if (boundary instanceof HistoryBoundary history && scope.conversation() != null) {
      payload.put("conversationId", scope.conversation().toString())
          .put("historyRevision", Long.toString(history.revision()))
          .put("watermark", Long.toString(history.watermark()))
          .put("beforeSequence", Long.toString(history.before()));
    } else {
      throw new IllegalArgumentException("Cursor boundary does not match its scope");
    }

    try {
      Key key = keys.current();
      byte[] header = ByteBuffer.allocate(HEADER_BYTES).put(VERSION)
          .putInt(key.unsignedKeyIdBits()).array();
      byte[] nonce = new byte[NONCE_BYTES];
      random.nextBytes(nonce);
      byte[] ciphertext = cipher(Cipher.ENCRYPT_MODE, key.secret(), header, nonce)
          .doFinal(JSON.writeValueAsBytes(payload));
      return Base64.getUrlEncoder().withoutPadding().encodeToString(
          ByteBuffer.allocate(header.length + nonce.length + ciphertext.length)
              .put(header).put(nonce).put(ciphertext).array());
    } catch (IOException | GeneralSecurityException | RuntimeException unavailable) {
      throw AUTHORITY_UNAVAILABLE.failure();
    }
  }

  /** Call only after establishing current disclosure of the scope. */
  Decoded open(Scope scope, String token) {
    var input = envelope(token);
    byte[] header = new byte[HEADER_BYTES];
    byte[] nonce = new byte[NONCE_BYTES];
    input.get(header).get(nonce);
    var id = ByteBuffer.wrap(header);
    if (id.get() != VERSION) throw INVALID_CURSOR.failure();
    Optional<SecretKey> key;
    try {
      key = Objects.requireNonNull(keys.lookup(id.getInt()));
    } catch (RuntimeException unavailable) {
      throw AUTHORITY_UNAVAILABLE.failure();
    }
    if (key.isEmpty()) throw INVALID_CURSOR.failure();

    byte[] plaintext;
    try {
      byte[] ciphertext = new byte[input.remaining()];
      input.get(ciphertext);
      plaintext = cipher(Cipher.DECRYPT_MODE, key.get(), header, nonce).doFinal(ciphertext);
    } catch (AEADBadTagException tampered) {
      throw INVALID_CURSOR.failure();
    } catch (GeneralSecurityException | RuntimeException unavailable) {
      throw AUTHORITY_UNAVAILABLE.failure();
    }
    Decoded decoded = parse(scope, plaintext);
    if (clock.instant().getEpochSecond() >= decoded.expiry()) throw CURSOR_EXPIRED.failure();
    return decoded;
  }

  private static ByteBuffer envelope(String token) {
    if (token == null || token.length() > 2048) throw INVALID_CURSOR.failure();
    byte[] bytes;
    try {
      bytes = Base64.getUrlDecoder().decode(token);
    } catch (IllegalArgumentException malformed) {
      throw INVALID_CURSOR.failure();
    }
    if (bytes.length <= HEADER_BYTES + NONCE_BYTES + TAG_BYTES
        || !Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).equals(token)) {
      throw INVALID_CURSOR.failure();
    }
    return ByteBuffer.wrap(bytes);
  }

  private static Decoded parse(Scope scope, byte[] plaintext) {
    try {
      var decoder = StandardCharsets.UTF_8.newDecoder();
      JsonNode json = JSON.readTree(decoder.decode(ByteBuffer.wrap(plaintext)).toString());
      boolean history = scope.conversation() != null;
      if (json == null || !json.isObject() || json.size() != (history ? 9 : 6)
          || !scope.kind().equals(field(json, "kind"))
          || !scope.actor().toString().equals(field(json, "actorId"))
          || !scope.session().toString().equals(field(json, "sessionId"))
          || !json.path("limit").isIntegralNumber() || !json.path("limit").canConvertToInt()
          || json.path("limit").intValue() != scope.limit()
          || !json.path("exp").isIntegralNumber() || !json.path("exp").canConvertToLong()) {
        throw INVALID_CURSOR.failure();
      }
      Boundary boundary;
      if (history) {
        if (!scope.conversation().toString().equals(field(json, "conversationId"))) {
          throw INVALID_CURSOR.failure();
        }
        boundary = new HistoryBoundary(decimal(json, "historyRevision"), decimal(json, "watermark"),
            decimal(json, "beforeSequence"));
      } else {
        boundary = new ListBoundary(
            DirectRestContracts.canonicalUuid(field(json, "afterConversationId"), INVALID_CURSOR));
      }
      return new Decoded(boundary, json.path("exp").longValue());
    } catch (IOException | IllegalArgumentException malformed) {
      throw INVALID_CURSOR.failure();
    }
  }

  private static String field(JsonNode json, String name) {
    var value = json.path(name);
    if (!value.isTextual()) throw INVALID_CURSOR.failure();
    return value.textValue();
  }

  private static long decimal(JsonNode json, String name) {
    String value = field(json, name);
    if (!value.matches("0|[1-9][0-9]{0,18}")) throw INVALID_CURSOR.failure();
    return Long.parseLong(value);
  }

  private static Cipher cipher(int mode, SecretKey key, byte[] header, byte[] nonce)
      throws GeneralSecurityException {
    if (!"AES".equals(key.getAlgorithm()) || key.getEncoded().length != 32) {
      throw new GeneralSecurityException("Expected an AES-256 cursor key");
    }
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(mode, key, new GCMParameterSpec(TAG_BYTES * Byte.SIZE, nonce));
    cipher.updateAAD(PURPOSE);
    cipher.updateAAD(new byte[] {0});
    cipher.updateAAD(header);
    return cipher;
  }
}
