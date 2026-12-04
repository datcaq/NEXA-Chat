package com.nexa.chat.backend.messaging;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.security.SecurityProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;

/** Applies the host handshake boundary before an installed transport sees an upgrade. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "nexa.messaging.realtime.host-candidate-enabled", havingValue = "true")
class DirectRealtimeHostConfiguration {
  private static final String CALLER = DirectRealtimeHostConfiguration.class.getName() + ".caller";

  @Bean
  FilterRegistrationBean<Filter> directRealtimeHandshake() {
    var registration = new FilterRegistrationBean<>(handshake());
    registration.addUrlPatterns("/realtime");
    registration.setOrder(SecurityProperties.DEFAULT_FILTER_ORDER + 1);
    return registration;
  }

  static VerifiedCaller caller(HttpServletRequest request) {
    return request.getAttribute(CALLER) instanceof VerifiedCaller caller ? caller : null;
  }

  static Filter handshake() {
    return (request, response, chain) -> {
      var input = (HttpServletRequest) request;
      var output = (HttpServletResponse) response;
      output.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
      if (!input.isSecure()) {
        output.setStatus(HttpServletResponse.SC_FORBIDDEN);
        return;
      }
      if (input.getQueryString() != null) {
        output.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        return;
      }
      if (!"websocket".equalsIgnoreCase(input.getHeader(HttpHeaders.UPGRADE))) {
        output.setStatus(HttpStatus.UPGRADE_REQUIRED.value());
        return;
      }
      String authorization = input.getHeader(HttpHeaders.AUTHORIZATION);
      var caller = input.getUserPrincipal() instanceof Authentication auth
          ? VerifiedCaller.fromAuthentication(auth) : null;
      if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)
          || caller == null || !caller.withinTokenLifetime()) {
        output.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        output.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        return;
      }
      input.setAttribute(CALLER, caller);
      chain.doFilter(request, response);
    };
  }
}
