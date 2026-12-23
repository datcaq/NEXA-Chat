package com.nexa.chat.backend.groups;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/** Loopback JWKS and ephemeral RSA keys for isolated verification tests. */
final class TestJwtIssuer implements AutoCloseable {
  static final String ISSUER = "https://issuer.example.test";
  final RSAKey firstKey = newKey("first");
  private final Clock clock;
  private final HttpServer server;
  private final AtomicReference<byte[]> jwks = new AtomicReference<>();

  TestJwtIssuer(Clock clock) throws IOException {
    this.clock = clock;
    publish(firstKey);
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/jwks",
        exchange -> {
          try (exchange) {
            byte[] response = jwks.get();
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
          }
        });
    server.start();
  }

  JwtDecoder verifier() {
    String uri = "http://127.0.0.1:" + server.getAddress().getPort() + "/jwks";
    return GroupResourceJwt.verifier(ISSUER, uri, clock);
  }

  JWTClaimsSet.Builder claims(UUID user, UUID session) {
    return new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .subject(user.toString())
        .claim("sid", session.toString())
        .audience("nexa-api")
        .issueTime(Date.from(clock.instant()))
        .expirationTime(Date.from(clock.instant().plusSeconds(900)));
  }

  String token(UUID user) {
    return sign(claims(user, UUID.randomUUID()).build());
  }

  String sign(JWTClaimsSet claims) {
    return sign(claims, firstKey, JWSAlgorithm.RS256, firstKey.getKeyID());
  }

  static String sign(JWTClaimsSet claims, RSAKey key, JWSAlgorithm algorithm, String kid) {
    try {
      var jwt = new SignedJWT(new JWSHeader.Builder(algorithm).keyID(kid).build(), claims);
      jwt.sign(new RSASSASigner(key));
      return jwt.serialize();
    } catch (JOSEException e) {
      throw new IllegalStateException("Could not sign test JWT", e);
    }
  }

  static RSAKey newKey(String kid) {
    try {
      return new RSAKeyGenerator(2048).keyID(kid).generate();
    } catch (JOSEException e) {
      throw new IllegalStateException("Could not generate ephemeral test RSA key", e);
    }
  }

  void publish(RSAKey key) {
    jwks.set(new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8));
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
