package com.nexa.chat.backend.groups;

import java.time.Clock;
import java.time.Duration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** Verifies AUTH-D4-R2 access tokens independently of server-side session admission. */
final class GroupResourceJwt {
  private static final String AUDIENCE = "nexa-api";
  private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);

  private GroupResourceJwt() {}

  static NimbusJwtDecoder verifier(String issuer, String jwkSetUri, Clock clock) {
    var decoder =
        NimbusJwtDecoder.withJwkSetUri(jwkSetUri).jwsAlgorithm(SignatureAlgorithm.RS256).build();
    var time = new JwtTimestampValidator(CLOCK_SKEW);
    time.setClock(clock);
    decoder.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(
            new JwtIssuerValidator(issuer), time, GroupResourceJwt::requiredClaims));
    return decoder;
  }

  private static OAuth2TokenValidatorResult requiredClaims(Jwt jwt) {
    if (jwt.getExpiresAt() == null
        || jwt.getAudience() == null
        || !jwt.getAudience().contains(AUDIENCE)) {
      return invalidClaims();
    }
    try {
      GroupPrincipal.from(jwt);
      return OAuth2TokenValidatorResult.success();
    } catch (IllegalArgumentException invalidIdentity) {
      return invalidClaims();
    }
  }

  private static OAuth2TokenValidatorResult invalidClaims() {
    return OAuth2TokenValidatorResult.failure(
        new OAuth2Error("invalid_token", "Invalid access token claims", null));
  }
}
