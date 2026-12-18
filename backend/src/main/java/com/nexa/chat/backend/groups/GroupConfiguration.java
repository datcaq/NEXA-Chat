package com.nexa.chat.backend.groups;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexa.chat.backend.security.SessionAuthority;
import java.util.LinkedHashMap;
import java.net.URI;
import java.time.Clock;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.*;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.annotation.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.AuthenticationEntryPointFailureHandler;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;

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
        if (authority == null) throw new JwtException("Session authority is unavailable");
        if (!authority.isCurrent(principal.userId(), principal.sessionId())) {
          throw new BadJwtException("Session is not current");
        }
      } catch (DataAccessException unavailable) {
        throw new JwtException("Session authority is unavailable", unavailable);
      }
      return verified;
    };
  }

  @Bean
  SecurityFilterChain security(HttpSecurity http, ObjectMapper json) throws Exception {
    AuthenticationEntryPoint entryPoint = (req, res, failure) -> {
      boolean unavailable = failure instanceof AuthenticationServiceException;
      res.setStatus(unavailable ? 503 : 401);
      res.setContentType("application/json");
      var envelope = new LinkedHashMap<String, Object>();
      envelope.put("code", unavailable ? "AUTHORITY_UNAVAILABLE" : "UNAUTHENTICATED");
      envelope.put("message", unavailable ? "Authority unavailable" : "Authentication required");
      envelope.put("requestId", UUID.randomUUID());
      String path = req.getServletPath();
      if (path.equals("/api/v1/inbox") || path.equals("/api/v1/capabilities")
          || path.equals("/api/v1/conversations") || path.startsWith("/api/v1/conversations/")
          || path.equals("/realtime") || path.startsWith("/realtime/")) {
        res.setHeader("Cache-Control", "no-store");
        if (!unavailable) res.setHeader("WWW-Authenticate", "Bearer");
        envelope.put("details", null);
        envelope.put("retryAfterSeconds", null);
      }
      json.writeValue(res.getWriter(), envelope);
    };

    return http.csrf(c -> c.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(a -> a.anyRequest().authenticated())
        .oauth2ResourceServer(o -> o.jwt(j -> {}).authenticationEntryPoint(entryPoint)
            .withObjectPostProcessor(new ObjectPostProcessor<BearerTokenAuthenticationFilter>() {
              @Override
              public <O extends BearerTokenAuthenticationFilter> O postProcess(O filter) {
                var failures = new AuthenticationEntryPointFailureHandler(entryPoint);
                failures.setRethrowAuthenticationServiceException(false);
                filter.setAuthenticationFailureHandler(failures);
                return filter;
              }
            }))
        .build();
  }
}
