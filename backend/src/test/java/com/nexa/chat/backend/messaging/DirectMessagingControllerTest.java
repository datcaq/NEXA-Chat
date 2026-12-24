package com.nexa.chat.backend.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.nexa.chat.backend.messaging.DirectMessagingController.OpenOutcome;
import com.nexa.chat.backend.messaging.DirectMessagingController.Operations;
import com.nexa.chat.backend.messaging.DirectMessagingController.SendOutcome;
import com.nexa.chat.backend.messaging.DirectRestContracts.Conversation;
import com.nexa.chat.backend.messaging.DirectRestContracts.Page;
import com.nexa.chat.backend.messaging.DirectRestContracts.PageRequest;
import com.nexa.chat.backend.messaging.DirectRestContracts.SendResult;
import com.nexa.chat.backend.messaging.DirectRestContracts.TextMessage;
import com.nexa.chat.backend.messaging.DirectRestContracts.TextRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.method.annotation.CurrentSecurityContextArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

final class DirectMessagingControllerTest {
  private static final UUID ACTOR = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final UUID PEER = UUID.fromString("a0000000-0000-4000-8000-000000000002");
  private static final UUID SESSION = UUID.fromString("b0000000-0000-4000-8000-000000000001");
  private static final UUID CONVERSATION = UUID.fromString("c0000000-0000-4000-8000-000000000001");
  private static final UUID GRANT = UUID.fromString("d0000000-0000-4000-8000-000000000001");
  private static final UUID CLIENT_KEY = UUID.fromString("e0000000-0000-4000-8000-000000000001");
  private static final UUID MESSAGE = UUID.fromString("f0000000-0000-4000-8000-000000000001");
  private static final Instant CREATED = Instant.parse("2026-12-01T06:00:01.123456Z");
  private static final String PREFIX = "/api/v1/conversations";
  private static final String MESSAGES = PREFIX + "/" + CONVERSATION + "/messages";
  private static final String AUTHORITY_HEADER = "X-Direct-Authority";
  private static final String BODY = "  Hello é  ";
  private static final String TEXT = """
      {"clientMessageId":"%s","type":"TEXT","body":"%s","attachmentIds":[],"replyToMessageId":null}
      """.formatted(CLIENT_KEY, BODY);
  private static final ObjectMapper JSON = new ObjectMapper();

  private final Operations operations = mock(Operations.class);
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    authenticate(token(ACTOR.toString(), SESSION.toString()));
    mvc = MockMvcBuilders.standaloneSetup(new DirectMessagingController(operations))
        .setCustomArgumentResolvers(new CurrentSecurityContextArgumentResolver()).build();
  }

  @AfterEach
  void clearAuthentication() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void registrationDefaultsOffAndRequiresAnOperationsBeanWhenEnabled() {
    var context = new ApplicationContextRunner().withUserConfiguration(DirectMessagingController.class);
    context.run(result -> assertThat(result).doesNotHaveBean(DirectMessagingController.class));
    context.withBean(Operations.class, () -> operations)
        .run(result -> assertThat(result).doesNotHaveBean(DirectMessagingController.class));
    context.withPropertyValues("nexa.messaging.direct-rest.enabled=true")
        .run(result -> assertThat(result).hasFailed());
  }

  @Test
  void projectsOnlyCanonicalUserAndSessionFromAnAuthenticatedJwt() {
    var principal = DirectVerifiedPrincipal.from(token(ACTOR.toString(), SESSION.toString()));
    assertThat(principal.userId()).isEqualTo(ACTOR);
    assertThat(principal.sessionId()).isEqualTo(SESSION);

    var unauthenticated = token(ACTOR.toString(), SESSION.toString());
    unauthenticated.setAuthenticated(false);
    var password = UsernamePasswordAuthenticationToken.authenticated("user", "credentials", List.of());
    for (var invalid : List.of(unauthenticated, password, token(ACTOR.toString(), null),
        token(null, SESSION.toString()),
        token(ACTOR.toString().toUpperCase(java.util.Locale.ROOT), SESSION.toString()),
        token(ACTOR.toString(), SESSION.toString().toUpperCase(java.util.Locale.ROOT)),
        token(ACTOR.toString(), 42), token("1-1-1-1-1", SESSION.toString()))) {
      assertThatThrownBy(() -> DirectVerifiedPrincipal.from(invalid))
          .isInstanceOf(DirectRestErrors.Failure.class)
          .hasMessage("UNAUTHENTICATED");
    }
  }

  @Test
  void missingOrMalformedSecurityContextCannotBeReplacedByAHeaderOrBody() throws Exception {
    SecurityContextHolder.clearContext();
    mvc.perform(post(MESSAGES).contentType(APPLICATION_JSON).content(TEXT)
            .header("Authorization", "Bearer unverified")
            .header(AUTHORITY_HEADER, GRANT).header("X-User-Id", ACTOR))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    authenticate(token(ACTOR.toString(), "malformed-session"));
    mvc.perform(send(TEXT)).andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
        .andExpect(jsonPath("$.acknowledgement").doesNotExist());
    verifyNoInteractions(operations);
  }

  @Test
  void openAndListUseProvisionalProjectionAndReadBounds() throws Exception {
    var conversation = new Conversation(CONVERSATION, PEER, "Direct chat", CREATED, CREATED, GRANT);
    when(operations.open(any(), eq(PEER)))
        .thenReturn(new OpenOutcome(conversation, true), new OpenOutcome(conversation, false));
    when(operations.list(any(), eq(new PageRequest(50, null))))
        .thenReturn(new Page<>(List.of(conversation), null));
    var request = post(PREFIX + "/direct").contentType(APPLICATION_JSON)
        .content("{\"peerUserId\":\"" + PEER + "\"}");
    String created = mvc.perform(request).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString();
    mvc.perform(request).andExpect(status().isOk());
    assertThat(JSON.readTree(created)).isEqualTo(JSON.readTree("""
        {"id":"%s","peerUserId":"%s","type":"DIRECT","title":"Direct chat",
         "createdAt":"2026-12-01T06:00:01.123456Z","updatedAt":"2026-12-01T06:00:01.123456Z",
         "directAuthorityId":"%s"}
        """.formatted(CONVERSATION, PEER, GRANT)));
    mvc.perform(get(PREFIX).param("type", "DIRECT")).andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].id").value(CONVERSATION.toString()))
        .andExpect(jsonPath("$.nextCursor").value(org.hamcrest.Matchers.nullValue()));
    mvc.perform(get(PREFIX).param("type", "GROUP"))
        .andExpect(result -> assertThat(result.getHandler()).isNull());
    verify(operations).list(any(), eq(new PageRequest(50, null)));
  }

  @Test
  void sendUsesOnlyFinalAdmissionAndSerializesStableCommittedEvidence() throws Exception {
    var message = new TextMessage(MESSAGE, CLIENT_KEY, CONVERSATION, ACTOR, Long.MAX_VALUE,
        CREATED, BODY);
    var result = new SendResult(message);
    var text = new TextRequest(CLIENT_KEY, BODY);
    when(operations.sendWithFinalAdmission(any(), eq(CONVERSATION), eq(GRANT), eq(text)))
        .thenReturn(new SendOutcome(result, false), new SendOutcome(result, true));
    String first = mvc.perform(send(TEXT)).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    String replay = mvc.perform(send(TEXT)).andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    assertThat(replay).isEqualTo(first);
    assertThat(JSON.readTree(first)).isEqualTo(JSON.readTree("""
        {"acknowledgement":{"messageId":"%s","clientMessageId":"%s","conversationId":"%s",
        "senderId":"%s","serverSequence":"9223372036854775807","createdAt":"2026-12-01T06:00:01.123456Z",
        "persisted":true},"message":{"messageId":"%s","clientMessageId":"%s","conversationId":"%s",
        "senderId":"%s","serverSequence":"9223372036854775807","createdAt":"2026-12-01T06:00:01.123456Z",
        "type":"TEXT","body":"%s"}}
        """.formatted(MESSAGE, CLIENT_KEY, CONVERSATION, ACTOR, MESSAGE, CLIENT_KEY, CONVERSATION,
        ACTOR, BODY)));
    var caller = ArgumentCaptor.forClass(DirectVerifiedPrincipal.class);
    verify(operations, times(2)).sendWithFinalAdmission(caller.capture(), eq(CONVERSATION),
        eq(GRANT), eq(text));
    assertThat(caller.getAllValues()).allSatisfy(value -> {
      assertThat(value.userId()).isEqualTo(ACTOR);
      assertThat(value.sessionId()).isEqualTo(SESSION);
    });
  }

  @Test
  void rejectsMalformedOrSpoofedInputsBeforeCallingOperations() throws Exception {
    for (String body : List.of(TEXT.replace("\"type\":\"TEXT\"", "\"type\":\"TEXT\",\"type\":\"TEXT\""),
        TEXT.replace("\"body\":", "\"senderId\":\"" + PEER + "\",\"body\":"),
        TEXT.replace("null", "false"), TEXT + " {}", "{}",
        TEXT.replace(CLIENT_KEY.toString(), "1-1-1-1-1"))) {
      mvc.perform(send(body)).andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
    mvc.perform(post(MESSAGES).contentType(APPLICATION_JSON)
            .content(new byte[] {(byte) 0xc3, 0x28}).header(AUTHORITY_HEADER, GRANT))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    mvc.perform(post(MESSAGES).contentType(APPLICATION_JSON).content(TEXT))
        .andExpect(status().isBadRequest());
    mvc.perform(post(MESSAGES).contentType(APPLICATION_JSON).content(TEXT)
            .header(AUTHORITY_HEADER, GRANT, GRANT))
        .andExpect(status().isBadRequest());
    mvc.perform(get(PREFIX + "/1-1-1-1-1/messages")).andExpect(status().isBadRequest());
    mvc.perform(get(MESSAGES).param("limit", "1", "2")).andExpect(status().isBadRequest());
    mvc.perform(get(MESSAGES).param("limit", "101")).andExpect(status().isBadRequest());
    mvc.perform(get(MESSAGES).param("offset", "5")).andExpect(status().isBadRequest());
    mvc.perform(post(PREFIX + "/direct").contentType(APPLICATION_JSON)
            .content("{\"peerUserId\":\"" + ACTOR + "\"}"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("SELF_CONVERSATION"));
    verifyNoInteractions(operations);
  }

  @Test
  void historyPassesOpaqueCursorAndSerializesEmptyPage() throws Exception {
    when(operations.history(any(), eq(CONVERSATION), eq(new PageRequest(1, "opaque-issued-token"))))
        .thenReturn(new Page<>(List.of(), null));
    String response = mvc.perform(get(MESSAGES).param("limit", "1").param("cursor", "opaque-issued-token"))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    assertThat(JSON.readTree(response)).isEqualTo(JSON.readTree("{\"items\":[],\"nextCursor\":null}"));
    verify(operations).history(any(), eq(CONVERSATION), eq(new PageRequest(1, "opaque-issued-token")));
  }

  @Test
  void admittedConflictConcealmentAndUnavailableUseSafeEnvelopes() throws Exception {
    when(operations.sendWithFinalAdmission(any(), any(), any(), any()))
        .thenThrow(DirectRestErrors.IDEMPOTENCY_CONFLICT.failure(),
            DirectRestErrors.NOT_FOUND.failure(), DirectRestErrors.AUTHORITY_UNAVAILABLE.failure());
    mvc.perform(send(TEXT)).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"))
        .andExpect(jsonPath("$.acknowledgement").doesNotExist());
    String response = mvc.perform(send(TEXT)).andExpect(status().isNotFound())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(header().doesNotExist("Retry-After"))
        .andExpect(content().contentTypeCompatibleWith(APPLICATION_JSON))
        .andReturn().getResponse().getContentAsString();
    var error = JSON.readTree(response);
    assertThat(UUID.fromString(error.required("requestId").textValue())).isNotNull();
    assertThat(error).isEqualTo(JSON.readTree("""
        {"code":"NOT_FOUND","message":"Resource not found","requestId":"%s",
         "details":null,"retryAfterSeconds":null}
        """.formatted(error.required("requestId").textValue())));
    mvc.perform(send(TEXT)).andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("AUTHORITY_UNAVAILABLE"))
        .andExpect(jsonPath("$.acknowledgement").doesNotExist());
  }

  private static JwtAuthenticationToken token(String subject, Object sid) {
    var jwt = Jwt.withTokenValue("spring-security-test-context").header("alg", "RS256");
    if (subject != null) jwt.subject(subject);
    if (sid != null) jwt.claim("sid", sid);
    return new JwtAuthenticationToken(jwt.build(), List.of(), "spring-security-test-context");
  }

  private static void authenticate(JwtAuthenticationToken jwt) {
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(jwt);
    SecurityContextHolder.setContext(context);
  }

  private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder send(
      String content) {
    return post(MESSAGES).contentType(APPLICATION_JSON).content(content).header(AUTHORITY_HEADER, GRANT);
  }
}
