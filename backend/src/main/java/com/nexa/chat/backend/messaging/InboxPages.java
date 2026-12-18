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
  record Page(List<InboxProjection.Row> items, String next, String snapshotRevision) {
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
    byte[] snapshot = snapshot(actor, scopes, rows);
    String revision = new java.math.BigInteger(1, snapshot).toString();
    int start = 0;
    long expiry = Math.addExact(now, lifetime);
    if (token != null) {
      if (token.length() != 102) throw new CursorFailure(DirectRestErrors.INVALID_CURSOR);
      byte[] raw;
      try {
        raw = Base64.getUrlDecoder().decode(token);
      } catch (IllegalArgumentException invalid) {
        throw new CursorFailure(DirectRestErrors.INVALID_CURSOR);
      }
      var decoded = ByteBuffer.wrap(raw);
      expiry = decoded.getLong();
      start = decoded.getInt();
      byte[] previous = new byte[32];
      decoded.get(previous);
      if (start <= 0 || start % limit != 0 || !MessageDigest.isEqual(
          token.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
          seal(actor, filter, limit, previous, expiry, start).getBytes(java.nio.charset.StandardCharsets.US_ASCII)))
        throw new CursorFailure(DirectRestErrors.INVALID_CURSOR);
      if (expiry <= now) throw new CursorFailure(DirectRestErrors.CURSOR_EXPIRED);
      if (!MessageDigest.isEqual(previous, snapshot) || start >= rows.size())
        throw new CursorFailure(DirectRestErrors.MEMBERSHIP_CHANGED);
    }
    int end = (int) Math.min((long) start + limit, rows.size());
    return new Page(rows.subList(start, end), end == rows.size() ? null :
        seal(actor, filter, limit, snapshot, expiry, end), revision);
  }

  static final class CursorFailure extends IllegalArgumentException {
    final DirectRestErrors error;
    CursorFailure(DirectRestErrors error) { super(error.name()); this.error = error; }
  }

  private Mac signer() {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(key);
      return mac;
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("Inbox signing unavailable", e);
    }
  }

  private String seal(VerifiedCaller actor, Filter filter, int limit, byte[] snapshot, long expiry, int offset) {
    byte[] header = ByteBuffer.allocate(44).putLong(expiry).putInt(offset).put(snapshot).array();
    Mac mac = signer();
    mac.update(("cursor/1|" + actor.userId() + "|" + actor.sessionId() + "|" + filter + "|" + limit)
        .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    return Base64.getUrlEncoder().withoutPadding().encodeToString(
        ByteBuffer.allocate(76).put(header).put(mac.doFinal(header)).array());
  }

  private byte[] snapshot(VerifiedCaller actor, List<InboxProjection.Scope> scopes, List<InboxProjection.Row> rows) {
    StringBuilder binding = new StringBuilder("snapshot/1|").append(actor.userId()).append('|')
        .append(actor.sessionId());
    scopes.stream().sorted(java.util.Comparator.comparing(InboxProjection.Scope::conversation))
        .forEach(s -> binding.append('|').append(s.conversation()).append(':')
            .append(s.lineage()).append(':').append(s.watermark()).append(':').append(s.revision())
            .append(':').append(s.title() == null ? -1 : s.title().length()).append(':').append(s.title()));
    for (var row : rows) binding.append('/').append(row.conversation()).append(':')
        .append(row.visibilityRevision()).append(':').append(row.visibleUpdatedAt()).append(':')
        .append(row.last() == null ? "-" : row.last().id());
    return signer().doFinal(binding.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }
}
