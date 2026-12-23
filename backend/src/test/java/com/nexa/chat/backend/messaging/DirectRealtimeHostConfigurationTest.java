package com.nexa.chat.backend.messaging;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class DirectRealtimeHostConfigurationTest {
  @Test
  void handshakeBoundaryIsOptInAndUsesOnlyTheRealtimeRoute() {
    var runner = new ApplicationContextRunner().withUserConfiguration(DirectRealtimeHostConfiguration.class);
    runner.run(context -> assertFalse(context.containsBean("directRealtimeHandshake")));
    runner.withPropertyValues("nexa.messaging.realtime.host-candidate-enabled=true").run(context -> {
      var configuration = context.getBean(DirectRealtimeHostConfiguration.class);
      assertEquals(List.of("/realtime"), List.copyOf(configuration.directRealtimeHandshake().getUrlPatterns()));
    });
  }

  @Test
  void rejectsInsecureQueryAndUnverifiedConnections() throws Exception {
    var insecure = upgrade();
    insecure.setSecure(false);
    assertRejected(403, insecure);
    var query = upgrade();
    query.setQueryString("authorization=fixture");
    assertRejected(400, query);
    var unverified = upgrade();
    unverified.addHeader(HttpHeaders.AUTHORIZATION, "Bearer fixture");
    assertRejected(401, unverified);
    var expired = upgrade();
    authenticated(expired, Instant.now().minusSeconds(600));
    assertRejected(401, expired);
  }

  @Test
  void passesOnlyTheResourceServerPrincipalToTheTransport() throws Exception {
    var request = upgrade();
    UUID actor = authenticated(request, Instant.now().plusSeconds(120));
    var response = new MockHttpServletResponse();
    var downstream = new MockFilterChain();
    DirectRealtimeHostConfiguration.handshake().doFilter(request, response, downstream);
    assertSame(request, downstream.getRequest());
    assertEquals(actor, DirectRealtimeHostConfiguration.caller(request).userId());
    assertEquals("no-store", response.getHeader(HttpHeaders.CACHE_CONTROL));
  }

  private static MockHttpServletRequest upgrade() {
    var request = new MockHttpServletRequest("GET", "/realtime");
    request.addHeader(HttpHeaders.UPGRADE, "websocket");
    request.setSecure(true);
    return request;
  }

  private static UUID authenticated(MockHttpServletRequest request, Instant expiry) {
    UUID actor = UUID.randomUUID();
    request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer fixture");
    var jwt = Jwt.withTokenValue("fixture").header("alg", "RS256").subject(actor.toString())
        .claim("sid", UUID.randomUUID().toString()).expiresAt(expiry).build();
    request.setUserPrincipal(new JwtAuthenticationToken(jwt, List.of()));
    return actor;
  }

  private static void assertRejected(int status, MockHttpServletRequest request) throws Exception {
    var response = new MockHttpServletResponse();
    var downstream = new MockFilterChain();
    DirectRealtimeHostConfiguration.handshake().doFilter(request, response, downstream);
    assertEquals(status, response.getStatus());
    assertNull(downstream.getRequest());
    assertNull(DirectRealtimeHostConfiguration.caller(request));
    assertEquals("no-store", response.getHeader(HttpHeaders.CACHE_CONTROL));
  }
}
