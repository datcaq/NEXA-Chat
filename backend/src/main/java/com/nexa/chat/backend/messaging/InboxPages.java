package com.nexa.chat.backend.messaging;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.SecretKey;

/** Internal continuation for a complete, re-admitted batch. No HTTP token format is registered. */
final class InboxPages {
  enum Filter { ALL, GROUP }
  record Page(List<InboxProjection.Row> items, String next) {
    Page { items = List.copyOf(items); }
  }

  private final InboxProjection projection;
  private final Clock clock;
  private final SecretKey key;
  private final long lifetime;

  InboxPages(InboxProjection projection, Clock clock, SecretKey key, Duration ttl) {
    this.projection = Objects.requireNonNull(projection);
    this.clock = Objects.requireNonNull(clock);
    this.key = Objects.requireNonNull(key);
    this.lifetime = ttl.toSeconds();
    if (lifetime <= 0) throw new IllegalArgumentException();
  }

  Page page(VerifiedCaller actor, List<InboxProjection.Scope> admitted, Filter filter, int limit, String token) {
    Objects.requireNonNull(filter);
    if (limit < 1 || limit > 100) throw new IllegalArgumentException();
    var scopes = List.copyOf(admitted);
    var rows = projection.load(actor, scopes).stream()
        .filter(row -> filter == Filter.ALL || row.type().equals("GROUP")).toList();
    long now = clock.instant().getEpochSecond();
    int start = 0;
    long expiry = Math.addExact(now, lifetime);
    if (token != null) {
      if (token.length() != 59) throw new IllegalArgumentException();
      var decoded = ByteBuffer.wrap(Base64.getUrlDecoder().decode(token));
      expiry = decoded.getLong();
      start = decoded.getInt();
      if (expiry <= now || start <= 0 || start >= rows.size() || start % limit != 0
          || !MessageDigest.isEqual(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
              seal(actor, filter, limit, scopes, rows, expiry, start)
                  .getBytes(java.nio.charset.StandardCharsets.US_ASCII))) throw new IllegalArgumentException();
    }
    int end = Math.min(start + limit, rows.size());
    return new Page(rows.subList(start, end), end == rows.size() ? null :
        seal(actor, filter, limit, scopes, rows, expiry, end));
  }

  private String seal(VerifiedCaller actor, Filter filter, int limit, List<InboxProjection.Scope> scopes,
                      List<InboxProjection.Row> rows, long expiry, int offset) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(key);
      var header = ByteBuffer.allocate(12).putLong(expiry).putInt(offset).array();
      mac.update(header);
      // IDs, revisions and timestamps only. Message bodies are immutable.
      StringBuilder binding = new StringBuilder("NEXA/INBOX/1|").append(actor.userId()).append('|')
          .append(actor.sessionId()).append('|').append(filter).append('|').append(limit);
      scopes.stream().sorted(java.util.Comparator.comparing(InboxProjection.Scope::conversation))
          .forEach(s -> binding.append('|').append(s.conversation()).append(':')
              .append(s.lineage()).append(':').append(s.watermark()).append(':').append(s.revision()));
      for (var row : rows) binding.append('/').append(row.conversation()).append(':')
          .append(row.visibilityRevision()).append(':').append(row.visibleUpdatedAt()).append(':')
          .append(row.last() == null ? "-" : row.last().id());
      byte[] signature = mac.doFinal(binding.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
      return Base64.getUrlEncoder().withoutPadding().encodeToString(
          ByteBuffer.allocate(44).put(header).put(signature).array());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("Inbox signing unavailable", e);
    }
  }
}
