package com.nexa.chat.backend.auth;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Auth access token policy. Supply keys and issuer from deployment configuration. */
final class AccessTokens {
  private static final String AUDIENCE = "nexa-api";
  private static final Duration TTL = Duration.ofMinutes(15);
  private static final Duration SKEW = Duration.ofSeconds(30);

  private final String issuer;
  private final String signingKeyId;
  private final RSASSASigner signer;
  private final Map<String, RSAPublicKey> verificationKeys;
  private final Clock clock;
  private final SessionAuthority authority;

  AccessTokens(String issuer, String signingKeyId, RSAPrivateKey signingKey,
      Map<String, RSAPublicKey> verificationKeys, Clock clock, SessionAuthority authority) {
    if (issuer == null || issuer.isBlank() || signingKeyId == null || signingKeyId.isBlank()) {
      throw new IllegalArgumentException("Issuer and signing key ID must be configured");
    }
    this.issuer = issuer;
    this.signingKeyId = signingKeyId;
    this.verificationKeys = Map.copyOf(verificationKeys);
    RSAPublicKey signingPublicKey = this.verificationKeys.get(signingKeyId);
    if (signingPublicKey == null || !signingPublicKey.getModulus().equals(signingKey.getModulus())) {
      throw new IllegalArgumentException("Signing key does not match its configured public key");
    }
    this.signer = new RSASSASigner(signingKey);
    this.clock = Objects.requireNonNull(clock);
    this.authority = Objects.requireNonNull(authority);
  }

  /** Issues only for a user/session binding already committed by the session authority. */
  String issue(UUID userId, UUID sessionId) throws JOSEException {
    return issueWithExpiry(userId, sessionId).value();
  }

  Issued issueWithExpiry(UUID userId, UUID sessionId) throws JOSEException {
    if (!authority.isCurrent(Objects.requireNonNull(userId), Objects.requireNonNull(sessionId))) {
      throw new IllegalStateException("Session is not current");
    }
    Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
    JWTClaimsSet claims = new JWTClaimsSet.Builder()
        .issuer(issuer).audience(AUDIENCE).subject(userId.toString()).claim("sid", sessionId.toString())
        .issueTime(Date.from(now)).expirationTime(Date.from(now.plus(TTL))).build();
    SignedJWT token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
        .keyID(signingKeyId).build(), claims);
    token.sign(signer);
    return new Issued(token.serialize(), now.plus(TTL));
  }

  Optional<Identity> verify(String serialized) {
    if (serialized == null || serialized.isBlank()) {
      return Optional.empty();
    }
    Identity identity;
    try {
      SignedJWT token = SignedJWT.parse(serialized);
      String keyId = token.getHeader().getKeyID();
      if (!JWSAlgorithm.RS256.equals(token.getHeader().getAlgorithm()) || keyId == null) {
        return Optional.empty();
      }
      RSAPublicKey key = verificationKeys.get(keyId);
      if (key == null || !token.verify(new RSASSAVerifier(key))) {
        return Optional.empty();
      }
      JWTClaimsSet claims = token.getJWTClaimsSet();
      Instant now = clock.instant();
      Date expiration = claims.getExpirationTime();
      Date notBefore = claims.getNotBeforeTime();
      if (!issuer.equals(claims.getIssuer()) || !claims.getAudience().contains(AUDIENCE)
          || expiration == null || !now.minus(SKEW).isBefore(expiration.toInstant())
          || (notBefore != null && now.plus(SKEW).isBefore(notBefore.toInstant()))) {
        return Optional.empty();
      }
      identity = new Identity(canonicalUuid(claims.getSubject()),
          canonicalUuid(claims.getStringClaim("sid")));
    } catch (ParseException | JOSEException | IllegalArgumentException rejected) {
      return Optional.empty();
    }
    return authority.isCurrent(identity.userId(), identity.sessionId())
        ? Optional.of(identity) : Optional.empty();
  }

  private static UUID canonicalUuid(String text) {
    if (text != null) {
      UUID parsed = UUID.fromString(text);
      if (parsed.toString().equals(text)) {
        return parsed;
      }
    }
    throw new IllegalArgumentException("Expected a canonical UUID claim");
  }

  static final class Issued {
    private final String value;
    private final Instant expiresAt;

    Issued(String value, Instant expiresAt) {
      this.value = value;
      this.expiresAt = expiresAt;
    }

    String value() { return value; }
    Instant expiresAt() { return expiresAt; }
  }

  record Identity(UUID userId, UUID sessionId) {}

  interface SessionAuthority {
    /** Checks the bound user and session together, including current revocation and expiry. */
    boolean isCurrent(UUID userId, UUID sessionId);
  }
}
