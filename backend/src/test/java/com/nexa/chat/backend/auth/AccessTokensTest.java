package com.nexa.chat.backend.auth;

import static org.junit.jupiter.api.Assertions.*;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class AccessTokensTest {
  private static final String ISSUER = "fixture-issuer";
  private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");
  private static RSAKey signingKey;
  private static RSAKey otherKey;
  private final UUID user = UUID.randomUUID();
  private final UUID session = UUID.randomUUID();
  private final AtomicBoolean current = new AtomicBoolean(true);

  @BeforeAll
  static void generateKeys() throws Exception {
    signingKey = new RSAKeyGenerator(2048).generate();
    otherKey = new RSAKeyGenerator(2048).generate();
  }

  @Test
  void roundTripBindsVerifiedUserSessionAndKidWithFifteenMinuteTtl() throws Exception {
    AccessTokens tokens = tokensAt(NOW);
    String raw = tokens.issue(user, session);
    SignedJWT jwt = SignedJWT.parse(raw);
    assertEquals("active", jwt.getHeader().getKeyID());
    assertEquals(JWSAlgorithm.RS256, jwt.getHeader().getAlgorithm());
    assertEquals(NOW.plusSeconds(900), jwt.getJWTClaimsSet().getExpirationTime().toInstant());
    assertEquals(Optional.of(new AccessTokens.Identity(user, session)), tokens.verify(raw));
    assertTrue(tokens.verify(signed(signingKey, "active", JWSAlgorithm.RS256,
        claims().subject(UUID.randomUUID().toString()).build())).isEmpty());
  }

  @Test
  void rejectsWrongSignatureKidAlgorithmIssuerAndAudience() throws Exception {
    AccessTokens tokens = tokensAt(NOW);
    assertTrue(tokens.verify(signed(otherKey, "active", JWSAlgorithm.RS256, claims().build())).isEmpty());
    assertTrue(tokens.verify(signed(signingKey, "unknown", JWSAlgorithm.RS256, claims().build())).isEmpty());
    assertTrue(tokens.verify(signed(signingKey, "active", JWSAlgorithm.RS512, claims().build())).isEmpty());
    assertTrue(tokens.verify(signed(signingKey, "active", JWSAlgorithm.RS256,
        claims().issuer("different").build())).isEmpty());
    assertTrue(tokens.verify(signed(signingKey, "active", JWSAlgorithm.RS256,
        claims().audience("different").build())).isEmpty());
  }

  @Test
  void requiresExpiryAndEnforcesSkewBoundaries() throws Exception {
    String issued = tokensAt(NOW).issue(user, session);
    assertTrue(tokensAt(NOW.plusSeconds(929)).verify(issued).isPresent());
    assertTrue(tokensAt(NOW.plusSeconds(930)).verify(issued).isEmpty());
    assertTrue(tokensAt(NOW).verify(signed(signingKey, "active", JWSAlgorithm.RS256,
        claims().expirationTime(null).build())).isEmpty());
    assertTrue(tokensAt(NOW).verify(signed(signingKey, "active", JWSAlgorithm.RS256,
        claims().notBeforeTime(Date.from(NOW.plusSeconds(31))).build())).isEmpty());
  }

  @Test
  void revocationAndMalformedSessionFailClosed() throws Exception {
    AccessTokens tokens = tokensAt(NOW);
    String issued = tokens.issue(user, session);
    assertTrue(tokens.verify(signed(signingKey, "active", JWSAlgorithm.RS256,
        claims().claim("sid", "1-1-1-1-1").build())).isEmpty());
    current.set(false);
    assertTrue(tokens.verify(issued).isEmpty());
    assertThrows(IllegalStateException.class, () -> tokens.issue(user, session));
  }

  @Test
  void checksOldConfiguredKeyAndRejectsMismatchedSigningPair() throws Exception {
    assertTrue(tokensAt(NOW).verify(signed(otherKey, "old", JWSAlgorithm.RS256,
        claims().build())).isPresent());
    assertThrows(IllegalArgumentException.class,
        () -> new AccessTokens(ISSUER, "active", signingKey.toRSAPrivateKey(),
            Map.of("active", otherKey.toRSAPublicKey()), Clock.systemUTC(), (a, b) -> true));
  }

  private AccessTokens tokensAt(Instant instant) throws Exception {
    return new AccessTokens(ISSUER, "active", signingKey.toRSAPrivateKey(),
        Map.of("active", signingKey.toRSAPublicKey(), "old", otherKey.toRSAPublicKey()),
        Clock.fixed(instant, ZoneOffset.UTC),
        (userId, sessionId) -> current.get() && user.equals(userId) && session.equals(sessionId));
  }

  private JWTClaimsSet.Builder claims() {
    return new JWTClaimsSet.Builder().issuer(ISSUER).audience("nexa-api").subject(user.toString())
        .claim("sid", session.toString()).expirationTime(Date.from(NOW.plusSeconds(900)));
  }

  private static String signed(RSAKey key, String kid, JWSAlgorithm algorithm, JWTClaimsSet claims)
      throws Exception {
    SignedJWT token = new SignedJWT(new JWSHeader.Builder(algorithm).keyID(kid).build(), claims);
    token.sign(new RSASSASigner(key));
    return token.serialize();
  }
}
