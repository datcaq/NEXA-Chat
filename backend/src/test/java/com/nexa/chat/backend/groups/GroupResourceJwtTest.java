package com.nexa.chat.backend.groups;

import static org.junit.jupiter.api.Assertions.*;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

class GroupResourceJwtTest {
  private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  private static TestJwtIssuer issuer;
  private final UUID user = UUID.randomUUID();
  private final UUID session = UUID.randomUUID();
  private JwtDecoder decoder;

  @BeforeAll
  static void startIssuer() throws Exception {
    issuer = new TestJwtIssuer(CLOCK);
  }

  @BeforeEach
  void freshDecoder() {
    issuer.publish(issuer.firstKey);
    decoder = issuer.verifier();
  }

  @AfterAll
  static void stopIssuer() {
    if (issuer != null) issuer.close();
  }

  private JWTClaimsSet.Builder claims() {
    return issuer.claims(user, session);
  }

  private void reject(JWTClaimsSet.Builder badClaims) {
    assertThrows(JwtException.class, () -> decoder.decode(issuer.sign(badClaims.build())));
  }

  @Test
  void verifiedRs256TokenPreservesUserAndSessionIdentity() {
    var jwt = decoder.decode(issuer.sign(claims().build()));
    assertEquals(new GroupPrincipal(user, session), GroupPrincipal.from(jwt));
  }

  @Test
  void rejectsBadSignatureEvenWithKnownKid() {
    var otherKey = TestJwtIssuer.newKey("other");
    String token =
        TestJwtIssuer.sign(claims().build(), otherKey, JWSAlgorithm.RS256, "first");
    assertThrows(JwtException.class, () -> decoder.decode(token));
  }

  @Test
  void rejectsWrongAlgorithmAndUnsignedTokens() {
    var claims = claims().build();
    String pss = TestJwtIssuer.sign(claims, issuer.firstKey, JWSAlgorithm.PS256, "first");
    assertThrows(JwtException.class, () -> decoder.decode(pss));
    assertThrows(JwtException.class, () -> decoder.decode(new PlainJWT(claims).serialize()));
  }

  @Test
  void rejectsWrongIssuerAndAudience() {
    reject(claims().issuer("https://other.example.test"));
    reject(claims().audience("other-api"));
    reject(claims().audience((String) null));
  }

  @Test
  void requiresExpiryAndAppliesThirtySecondClockSkew() {
    reject(claims().expirationTime(null));
    reject(expiringAt(NOW.minusSeconds(31)));
    var atBoundary = issuer.sign(expiringAt(NOW.minusSeconds(30)).build());
    assertEquals(user, GroupPrincipal.from(decoder.decode(atBoundary)).userId());
    reject(claims().notBeforeTime(Date.from(NOW.plusSeconds(31))));
  }

  private JWTClaimsSet.Builder expiringAt(Instant expiry) {
    return claims().issueTime(Date.from(expiry.minusSeconds(900))).expirationTime(Date.from(expiry));
  }

  @ParameterizedTest
  @ValueSource(strings = {"sub", "sid"})
  void requiresCanonicalUuidClaims(String claim) {
    reject(claims().claim(claim, null));
    reject(claims().claim(claim, "1-1-1-1-1"));
    reject(claims().claim(claim, "not-a-uuid"));
  }

  @Test
  void rejectsUnknownKid() {
    var token =
        TestJwtIssuer.sign(claims().build(), issuer.firstKey, JWSAlgorithm.RS256, "unknown");
    assertThrows(JwtException.class, () -> decoder.decode(token));
  }

  @Test
  void acceptsRotatedKeyByKidWithoutRecreatingDecoder() {
    assertEquals("first", decoder.decode(issuer.sign(claims().build())).getHeaders().get("kid"));
    var rotated = TestJwtIssuer.newKey("second");
    issuer.publish(rotated);
    var token = TestJwtIssuer.sign(claims().build(), rotated, JWSAlgorithm.RS256, "second");
    assertEquals("second", decoder.decode(token).getHeaders().get("kid"));
  }

  @Test
  void absentRuntimeIssuerOrJwksFailsClosed() {
    var config = new GroupConfiguration();
    var token = issuer.sign(claims().build());
    assertThrows(JwtException.class, () -> config.jwtDecoder("", "", null).decode(token));
    assertThrows(
        JwtException.class, () -> config.jwtDecoder(TestJwtIssuer.ISSUER, "", null).decode(token));
  }
}
