package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRestContracts.AUTHORITY_HEADER;
import static com.nexa.chat.backend.messaging.DirectRestErrors.INVALID_REQUEST;
import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

import com.nexa.chat.backend.messaging.DirectRestContracts.Conversation;
import com.nexa.chat.backend.messaging.DirectRestContracts.Page;
import com.nexa.chat.backend.messaging.DirectRestContracts.PageRequest;
import com.nexa.chat.backend.messaging.DirectRestContracts.SendResult;
import com.nexa.chat.backend.messaging.DirectRestContracts.TextMessage;
import com.nexa.chat.backend.messaging.DirectRestContracts.TextRequest;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.CurrentSecurityContext;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

/** Provisional DIRECT REST. The flag and owner-composed Operations bean are absent by default. */
@RestController
@RequestMapping(path = "/api/v1/conversations", produces = APPLICATION_JSON_VALUE)
@ConditionalOnProperty(name = "nexa.messaging.direct-rest.enabled", havingValue = "true")
final class DirectMessagingController {
  private final Operations operations;
  @org.springframework.beans.factory.annotation.Autowired(required=false)
  private MediaSettlement media;
  @org.springframework.beans.factory.annotation.Autowired(required=false)
  private ServingReceipts receipts;

  DirectMessagingController(Operations operations) {
    this.operations = operations;
  }

  @PostMapping(path = "/direct", consumes = APPLICATION_JSON_VALUE)
  ResponseEntity<Conversation> open(@CurrentSecurityContext(expression = "authentication")
      Authentication authentication, @RequestParam MultiValueMap<String, String> query,
      @RequestBody(required = false) byte[] content) {
    var principal = DirectVerifiedPrincipal.from(authentication);
    requireNoQuery(query);
    UUID peer = DirectRestContracts.peer(content);
    if (peer.equals(principal.userId())) throw DirectRestErrors.SELF_CONVERSATION.failure();
    OpenOutcome outcome = operations.open(principal, peer);
    return response(outcome.created() ? 201 : 200, outcome.conversation());
  }

  @GetMapping(params = "type=DIRECT")
  ResponseEntity<Page<Conversation>> list(@CurrentSecurityContext(expression = "authentication")
      Authentication authentication, @RequestParam MultiValueMap<String, String> query,
      @RequestBody(required = false) byte[] content) {
    var principal = DirectVerifiedPrincipal.from(authentication);
    requireNoBody(content);
    return response(200, operations.list(principal, DirectRestContracts.page(query, true)));
  }

  @GetMapping("/{conversationId}")
  ResponseEntity<Conversation> get(@CurrentSecurityContext(expression = "authentication")
      Authentication authentication, @PathVariable String conversationId,
      @RequestParam MultiValueMap<String, String> query, @RequestBody(required = false) byte[] content) {
    var principal = DirectVerifiedPrincipal.from(authentication);
    requireNoBody(content);
    requireNoQuery(query);
    return response(200, operations.get(principal,
        DirectRestContracts.canonicalUuid(conversationId, INVALID_REQUEST)));
  }

  @PostMapping(path = "/{conversationId}/messages", consumes = APPLICATION_JSON_VALUE)
  ResponseEntity<SendResult> send(@CurrentSecurityContext(expression = "authentication")
      Authentication authentication, @PathVariable String conversationId,
      @RequestParam MultiValueMap<String, String> query, HttpServletRequest request,
      @RequestBody(required = false) byte[] content) {
    var principal = DirectVerifiedPrincipal.from(authentication);
    requireNoQuery(query);
    UUID conversation = DirectRestContracts.canonicalUuid(conversationId, INVALID_REQUEST);
    var headerValues = Collections.list(request.getHeaders(AUTHORITY_HEADER));
    if (headerValues.size() != 1) throw INVALID_REQUEST.failure();
    UUID authority = DirectRestContracts.canonicalUuid(headerValues.getFirst(), INVALID_REQUEST);
    var parsed = DirectRestContracts.text(content,media != null);
    SendOutcome outcome = parsed.attachments().isEmpty()
        ? operations.sendWithFinalAdmission(principal,conversation,authority,parsed)
        : ((DirectRestOperations)operations).sendWithFinalAdmission(principal,conversation,authority,
            parsed,media::notifyCreated);
    return response(outcome.replay() ? 200 : 201, outcome.result());
  }

  @GetMapping("/{conversationId}/messages")
  ResponseEntity<?> history(@CurrentSecurityContext(expression = "authentication")
      Authentication authentication, @PathVariable String conversationId,
      @RequestParam MultiValueMap<String, String> query, HttpServletRequest request,
      @RequestBody(required = false) byte[] content) {
    var principal = DirectVerifiedPrincipal.from(authentication);
    requireNoBody(content);
    UUID conversation = DirectRestContracts.canonicalUuid(conversationId, INVALID_REQUEST);
    var page=operations.history(principal, conversation, DirectRestContracts.page(query, false));
    if (receipts==null || request.getHeader("X-Visibility-Revision")==null) return response(200,page);
    var target=ServingReceipts.scope(request,conversationId);
    return response(200, receipts.events.project(authentication,target,page));
  }

  @ExceptionHandler(DirectRestErrors.Failure.class)
  ResponseEntity<DirectRestErrors.ErrorBody> problem(DirectRestErrors.Failure failure) {
    return failure.error().response();
  }

  private static void requireNoBody(byte[] content) {
    if (content != null && content.length != 0) throw INVALID_REQUEST.failure();
  }

  private static void requireNoQuery(MultiValueMap<String, String> query) {
    if (!query.isEmpty()) throw INVALID_REQUEST.failure();
  }

  private static <T> ResponseEntity<T> response(int status, T body) {
    return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
  }

  /** Owner-composed boundary. Every returned projection has passed current response admission. */
  interface Operations {
    OpenOutcome open(DirectVerifiedPrincipal principal, UUID peerUserId);

    Page<Conversation> list(DirectVerifiedPrincipal principal, PageRequest page);

    default Conversation get(DirectVerifiedPrincipal principal, UUID conversation) {
      throw DirectRestErrors.NOT_FOUND.failure();
    }

    /**
     * Freeze the submitted key, scope, authority and exact TEXT. Return only an admitted committed
     * result. An idempotency conflict also requires final disclosure admission of both scopes.
     */
    SendOutcome sendWithFinalAdmission(DirectVerifiedPrincipal principal, UUID conversationId,
                                       UUID originalAuthority, TextRequest request);

    Page<TextMessage> history(DirectVerifiedPrincipal principal, UUID conversationId,
                              PageRequest page);
  }

  record OpenOutcome(Conversation conversation, boolean created) {}

  record SendOutcome(SendResult result, boolean replay) {}
}
