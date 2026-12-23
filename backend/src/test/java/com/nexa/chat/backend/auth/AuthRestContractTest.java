package com.nexa.chat.backend.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nexa.chat.backend.groups.GroupConfiguration;
import com.nexa.chat.backend.security.SessionAuthority;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(AuthRestController.class)
@Import({AuthRestSecurity.class, AuthRestService.class, GroupConfiguration.class,
    AuthRestContractTest.Fixtures.class})
class AuthRestContractTest {
  private static final UUID USER = UUID.randomUUID();
  private static final UUID SESSION = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-12-01T00:00:00.123456789Z");
  private static final Instant ABSOLUTE_EXPIRY = NOW.plusSeconds(30 * 86400L);
  private static final String LOGIN = """
      {"phoneE164":"+442079460958","password":"fixture"}
      """;

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired AccessTokens access;
  @MockitoBean AuthRestService.Store store;
  @MockitoBean SessionAuthority authority;

  @Test
  void loginValidatesBodyAndDoesNotAcceptCallerIdentity() throws Exception {
    for (String invalid : new String[] {
        "", "{", "null", "[]", "{}", "{\"phoneE164\":123,\"password\":\"fixture\"}",
        "{\"phoneE164\":\"02079460958\",\"password\":\"fixture\"}",
        "{\"phoneE164\":\"+442079460958\",\"password\":null}",
        "{\"phoneE164\":\"+442079460958\",\"password\":\"fixture\",\"userId\":\"foreign\"}"}) {
      mvc.perform(post(AuthRestController.LOGIN).contentType("application/json").content(invalid))
          .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
          .andExpect(jsonPath("$.message").isNotEmpty()).andExpect(jsonPath("$.requestId").isNotEmpty());
    }
    verifyNoInteractions(store);
  }

  @Test
  void loginReturnsExactProjectionAndOnlyPersistsAHash() throws Exception {
    when(store.open(eq(USER), anyString(), eq(NOW), eq(ABSOLUTE_EXPIRY)))
        .thenReturn(Optional.of(new AuthRestService.Opened(SESSION, false, ABSOLUTE_EXPIRY)));
    when(authority.isCurrent(USER, SESSION)).thenReturn(true);
    var result = mvc.perform(post(AuthRestController.LOGIN).contentType("application/json").content(LOGIN))
        .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.length()").value(6))
        .andExpect(jsonPath("$.user.length()").value(2))
        .andExpect(jsonPath("$.user.id").value(USER.toString()))
        .andExpect(jsonPath("$.user.profileComplete").value(false))
        .andExpect(jsonPath("$.sessionId").value(SESSION.toString()))
        .andExpect(jsonPath("$.accessExpiresAt").value("2026-12-01T00:15:00Z"))
        .andExpect(jsonPath("$.refreshExpiresAt").value("2026-12-31T00:00:00.123456789Z"))
        .andReturn();
    var response = json.readTree(result.getResponse().getContentAsString());
    String refresh = response.required("refreshToken").textValue();
    assertFalse(refresh.isBlank());
    assertEquals(Optional.of(new AccessTokens.Identity(USER, SESSION)),
        access.verify(response.required("accessToken").textValue()));
    verify(store).open(USER, hash(refresh), NOW, ABSOLUTE_EXPIRY);
  }

  @Test
  void wrongPasswordAndUnknownNumberHaveSamePublicError() throws Exception {
    String wrong = LOGIN.replace("fixture", "wrong");
    String unknown = LOGIN.replace("+442079460958", "+12025550123");
    var first = error(wrong);
    var second = error(unknown);
    assertEquals(first.path("message"), second.path("message"));
    verifyNoInteractions(store);
  }

  @Test
  void profileUsesOnlyVerifiedPrincipalAndIncludesRequiredNullFields() throws Exception {
    when(authority.isCurrent(USER, SESSION)).thenReturn(true);
    when(store.profile(USER)).thenReturn(Optional.of(new AuthRestController.Profile(
        USER, null, null, null, false, Long.MAX_VALUE)));
    String bearer = access.issue(USER, SESSION);
    String response = mvc.perform(get(AuthRestController.PROFILE).header("Authorization", "Bearer " + bearer)
            .param("userId", UUID.randomUUID().toString()))
        .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(6))
        .andExpect(jsonPath("$.id").value(USER.toString()))
        .andExpect(jsonPath("$.profileComplete").value(false)).andReturn().getResponse().getContentAsString();
    var body = json.readTree(response);
    for (String field : new String[] {"displayName", "bio", "avatarUrl"}) {
      assertTrue(body.required(field).isNull());
    }
    assertEquals(Long.MAX_VALUE, body.required("version").longValue());
    verify(store).profile(USER);

    when(store.profile(USER)).thenReturn(Optional.empty());
    mvc.perform(get(AuthRestController.PROFILE).header("Authorization", "Bearer " + bearer))
        .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    when(store.profile(USER)).thenReturn(Optional.of(new AuthRestController.Profile(
        UUID.randomUUID(), null, null, null, true, 0)));
    mvc.perform(get(AuthRestController.PROFILE).header("Authorization", "Bearer " + bearer))
        .andExpect(status().isServiceUnavailable());
  }

  @Test
  void missingInvalidAndRevokedBearerCannotReadProfile() throws Exception {
    mvc.perform(get(AuthRestController.PROFILE)).andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    mvc.perform(get(AuthRestController.PROFILE).header("Authorization", "Bearer invalid"))
        .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    when(authority.isCurrent(USER, SESSION)).thenReturn(true);
    String issued = access.issue(USER, SESSION);
    when(authority.isCurrent(USER, SESSION)).thenReturn(false);
    mvc.perform(get(AuthRestController.PROFILE).header("Authorization", "Bearer " + issued))
        .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    verifyNoInteractions(store);
  }

  @Test
  void refreshHashesBothCredentialsAndPreservesAbsoluteExpiry() throws Exception {
    when(authority.isCurrent(USER, SESSION)).thenReturn(true);
    when(store.rotate(eq(hash("old")), anyString(), eq(NOW)))
        .thenReturn(Optional.of(new AuthRestService.Rotated(USER, SESSION, ABSOLUTE_EXPIRY)))
        .thenReturn(Optional.empty());
    String response = mvc.perform(post(AuthRestController.REFRESH).contentType("application/json")
            .content("{\"refreshToken\":\"old\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(5))
        .andExpect(jsonPath("$.sessionId").value(SESSION.toString()))
        .andExpect(jsonPath("$.accessExpiresAt").value("2026-12-01T00:15:00Z"))
        .andExpect(jsonPath("$.refreshExpiresAt").value("2026-12-31T00:00:00.123456789Z"))
        .andReturn().getResponse().getContentAsString();
    var body = json.readTree(response);
    assertNotEquals("old", body.required("refreshToken").textValue());
    assertTrue(access.verify(body.required("accessToken").textValue()).isPresent());
    verify(store).rotate(hash("old"), hash(body.required("refreshToken").textValue()), NOW);
    mvc.perform(post(AuthRestController.REFRESH).contentType("application/json")
            .content("{\"refreshToken\":\"old\"}"))
        .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
  }

  @Test
  void refreshAndLogoutRejectMalformedBodiesAndRecognizedLogoutIsEmpty204() throws Exception {
    for (String route : new String[] {AuthRestController.REFRESH, AuthRestController.LOGOUT}) {
      mvc.perform(post(route).contentType("application/json").content("{\"refreshToken\":false}"))
          .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
    when(store.revoke(hash("recognized"), NOW)).thenReturn(true);
    for (int call = 0; call < 2; call++) {
      mvc.perform(post(AuthRestController.LOGOUT).contentType("application/json")
              .content("{\"refreshToken\":\"recognized\"}"))
          .andExpect(status().isNoContent()).andExpect(content().string(""));
    }
    mvc.perform(post(AuthRestController.LOGOUT).contentType("application/json")
            .content("{\"refreshToken\":\"unknown\"}"))
        .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
  }

  @Test
  void mapsRateLimitAndStorageOutageWithoutLeakingDetails() throws Exception {
    when(store.open(eq(USER), anyString(), eq(NOW), eq(ABSOLUTE_EXPIRY)))
        .thenThrow(AuthRestController.Problem.RATE_LIMITED.failure())
        .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("internal details"));
    mvc.perform(post(AuthRestController.LOGIN).contentType("application/json").content(LOGIN))
        .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    mvc.perform(post(AuthRestController.LOGIN).contentType("application/json").content(LOGIN))
        .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.message").value("Service unavailable"));
  }

  private com.fasterxml.jackson.databind.JsonNode error(String request) throws Exception {
    return json.readTree(mvc.perform(post(AuthRestController.LOGIN).contentType("application/json").content(request))
        .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
        .andExpect(jsonPath("$.length()").value(3)).andReturn().getResponse().getContentAsString());
  }

  private static String hash(String text) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
        .digest(text.getBytes(StandardCharsets.UTF_8)));
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Fixtures {
    @Bean Clock clock() { return Clock.fixed(NOW, ZoneOffset.UTC); }

    @Bean AccountPasswordCheck accounts() {
      var encoder = new BCryptPasswordEncoder(4);
      var account = new AccountPasswordCheck.Account(USER, true, encoder.encode("fixture"));
      return new AccountPasswordCheck(phone -> "+442079460958".equals(phone)
          ? Optional.of(account) : Optional.empty(),
          new PasswordVerification(encoder, encoder.encode("dummy-fixture")));
    }

    @Bean AccessTokens accessTokens(Clock clock, SessionAuthority authority) throws Exception {
      var key = new RSAKeyGenerator(2048).generate();
      return new AccessTokens("test-issuer", "test-key", key.toRSAPrivateKey(),
          Map.of("test-key", key.toRSAPublicKey()), clock, authority);
    }
  }
}

@WebMvcTest(AuthRestController.class)
@Import({AuthRestSecurity.class, AuthRestService.class, GroupConfiguration.class})
class AuthRestUnavailableTest {
  @Autowired MockMvc mvc;

  @Test
  void missingRuntimeDependenciesNeverReturnCredentials() throws Exception {
    mvc.perform(post(AuthRestController.LOGIN).contentType("application/json")
            .content("{\"phoneE164\":\"+442079460958\",\"password\":\"fixture\"}"))
        .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.length()").value(3))
        .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    for (String path : new String[] {AuthRestController.REFRESH, AuthRestController.LOGOUT}) {
      mvc.perform(post(path).contentType("application/json").content("{\"refreshToken\":\"fixture\"}"))
          .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.length()").value(3))
          .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    }
    mvc.perform(get(AuthRestController.PROFILE)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/v1/groups")).andExpect(status().isUnauthorized());
  }
}
