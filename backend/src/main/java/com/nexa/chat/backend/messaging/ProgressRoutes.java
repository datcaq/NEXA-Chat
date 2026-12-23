package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRestErrors.*;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** No history is acknowledged until the authenticated actor proves a visible prefix. */
@RestController
@org.springframework.context.annotation.Profile({"direct-disposable-test","serving-candidate"})
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
    name={"nexa.premium.discovery.enabled","nexa.premium.inbox.enabled","nexa.premium.read-cursor.enabled"},
    havingValue="true")
final class ProgressRoutes {
  private static final ObjectReader JSON = new ObjectMapper().readerFor(JsonNode.class)
      .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
      .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  private static final int MAX_BYTES = 16384;
  final InboxHost host;
  final RecipientProgress service;

  ProgressRoutes(InboxCandidateController controller) {
    InboxHost host = controller.host();
    this.host = Objects.requireNonNull(host);
    service = new RecipientProgress(host);
  }


  record Threshold(UUID throughMessageId, String serverSequence, String visibilityRevision, String revision) {}

  @PutMapping(value="/api/v1/conversations/{conversation}/read-cursor", consumes="application/json")
  ResponseEntity<?> direct(Authentication authentication, @PathVariable("conversation") String conversation,
                           HttpServletRequest request) {
    return mutate(authentication, conversation, request, false);
  }

  @PutMapping(value="/api/v1/groups/{conversation}/read-cursor", consumes="application/json")
  ResponseEntity<?> group(Authentication authentication, @PathVariable("conversation") String conversation,
                          HttpServletRequest request) {
    return mutate(authentication, conversation, request, true);
  }

  private static UUID id(String value) { return DirectRestContracts.canonicalUuid(value, INVALID_REQUEST); }

  static JsonNode parse(HttpServletRequest request) {
    if (request.getContentLengthLong() > MAX_BYTES || request.getQueryString() != null
        || request.getHeader("Content-Encoding") != null) throw INVALID_REQUEST.failure();
    try {
      var bytes = request.getInputStream().readNBytes(MAX_BYTES + 1);
      if (bytes.length > MAX_BYTES) throw INVALID_REQUEST.failure();
      JsonNode node = JSON.readValue(bytes);
      if (node == null || !node.isObject()) throw INVALID_REQUEST.failure();
      return node;
    } catch (IOException invalid) {
      throw INVALID_REQUEST.failure();
    }
  }

  private ResponseEntity<?> mutate(Authentication auth, String path, HttpServletRequest request, boolean group) {
    UUID conversation = id(path);
    var headers = Collections.list(request.getHeaders(DirectRestContracts.AUTHORITY_HEADER));
    if (headers.size() != (group ? 0 : 1)) throw INVALID_REQUEST.failure();
    var body = parse(request);
    if (body.size() != (group ? 4 : 3)) throw INVALID_REQUEST.failure();
    UUID lineage = id(group ? body.path("membershipPeriodId").textValue() : headers.getFirst());
    UUID through = id(body.path("throughMessageId").textValue());
    String revision = body.path("visibilityRevision").textValue();
    if (revision == null || !revision.matches("0|[1-9][0-9]{0,18}")) throw INVALID_REQUEST.failure();
    long visibility;
    try { visibility = Long.parseLong(revision); }
    catch (NumberFormatException overflow) { throw INVALID_REQUEST.failure(); }
    var observed = body.path("observedMessageIds");
    if (!observed.isArray() || observed.isEmpty() || observed.size() > 256) throw INVALID_REQUEST.failure();
    var ids = new ArrayList<UUID>();
    for (var value : observed) ids.add(id(value.textValue()));
    if (!through.equals(ids.getLast()) || new HashSet<>(ids).size() != ids.size()) throw INVALID_REQUEST.failure();

    var target = new RecipientProgress.Target(conversation,lineage,visibility);
    host.withScope(auth,conversation,lineage,visibility,(actor,row) -> {
      if (group != row.type().equals("GROUP")) throw NOT_FOUND.failure();
      return true;
    });
    var committed = service.advance(auth,target,through,ids);
    var current = service.current(auth,target);
    if (current == null || current.sequence() < committed.sequence()) throw MEMBERSHIP_CHANGED.failure();
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
        new Threshold(current.throughMessageId(), Long.toString(current.sequence()), revision,
            Long.toString(current.revision())));
  }

  @ExceptionHandler(DirectRestErrors.Failure.class)
  ResponseEntity<?> invalid(DirectRestErrors.Failure cause) { return cause.error().response(); }

  @ExceptionHandler(DirectMessagingService.Rejected.class)
  ResponseEntity<?> denied(DirectMessagingService.Rejected cause) {
    return switch (cause.failure()) {
      case UNAUTHENTICATED -> UNAUTHENTICATED.response();
      case DENIED -> NOT_FOUND.response();
      default -> AUTHORITY_UNAVAILABLE.response();
    };
  }

  @ExceptionHandler(com.nexa.chat.backend.groups.GroupProblem.class)
  ResponseEntity<?> groupFailure(com.nexa.chat.backend.groups.GroupProblem cause) {
    return switch (cause.status) {
      case 401 -> UNAUTHENTICATED.response();
      case 404 -> NOT_FOUND.response();
      default -> AUTHORITY_UNAVAILABLE.response();
    };
  }

  @ExceptionHandler({org.springframework.dao.DataAccessException.class,
      org.springframework.transaction.TransactionException.class})
  ResponseEntity<?> unavailable() { return AUTHORITY_UNAVAILABLE.response(); }
}
