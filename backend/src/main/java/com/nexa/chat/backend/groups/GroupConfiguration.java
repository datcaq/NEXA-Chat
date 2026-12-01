package com.nexa.chat.backend.groups;

import com.nexa.chat.backend.security.SessionAuthority;
import java.net.URI;
import java.time.Clock;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.*;
import org.springframework.dao.DataAccessException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class GroupConfiguration {
  @Bean
  @ConditionalOnMissingBean
  GroupDirectory unavailableDirectory() {
    return new GroupDirectory() {
      public void requireExistingUser(UUID user) {
        throw unavailable();
      }

      public void requireEligibleInvitation(UUID a, UUID b) {
        throw unavailable();
      }

      private GroupProblem unavailable() {
        return new GroupProblem(
            503, "DIRECTORY_UNAVAILABLE", "User directory integration is not configured");
      }
    };
  }

  @Bean
  @ConditionalOnMissingBean
  JwtDecoder jwtDecoder(
      @Value("${NEXA_AUTH_ISSUER:}") String issuer,
      @Value("${NEXA_AUTH_JWK_SET_URI:}") String jwkSetUri,
      ObjectProvider<SessionAuthority> authorities) {
    if (issuer.isBlank() || jwkSetUri.isBlank()) {
      return token -> {
        throw new BadJwtException("JWT issuer and JWK Set URI must be configured");
      };
    }
    URI jwks = URI.create(jwkSetUri);
    if (!"https".equalsIgnoreCase(jwks.getScheme()) || jwks.getHost() == null
        || jwks.getUserInfo() != null || jwks.getFragment() != null) {
      throw new IllegalArgumentException("NEXA_AUTH_JWK_SET_URI must be an HTTPS JWK Set URI");
    }
    JwtDecoder verifier = GroupResourceJwt.verifier(issuer, jwkSetUri, Clock.systemUTC());
    return token -> {
      Jwt verified = verifier.decode(token);
      GroupPrincipal principal = GroupPrincipal.from(verified);
      try {
        SessionAuthority authority = authorities.getIfAvailable();
        if (authority == null || !authority.isCurrent(principal.userId(), principal.sessionId())) {
          throw new BadJwtException("Session is not current");
        }
      } catch (DataAccessException unavailable) {
        throw new BadJwtException("Session authority is unavailable");
      }
      return verified;
    };
  }

  @Bean
  SecurityFilterChain security(HttpSecurity http) throws Exception {
    return http.csrf(c -> c.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(a -> a.anyRequest().authenticated())
        .oauth2ResourceServer(
            o ->
                o.jwt(j -> {})
                    .authenticationEntryPoint(
                        (req, res, e) -> {
                          res.setStatus(401);
                          res.setContentType("application/json");
                          res.getWriter()
                              .write(
                                  "{\"code\":\"UNAUTHENTICATED\",\"message\":\"Authentication"
                                      + " required\",\"requestId\":\""
                                      + UUID.randomUUID()
                                      + "\"}");
                        }))
        .build();
  }
}
