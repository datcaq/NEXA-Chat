package com.nexa.chat.backend.groups;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.io.IOException;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile({"direct-disposable-test","serving-candidate"})
@ConditionalOnProperty(name = {"nexa.messaging.group-candidate.enabled",
    "nexa.groups.membership-period-candidate.enabled",
    "nexa.messaging.group-send-candidate.enabled"}, havingValue = "true")
class GroupSendCandidateController {
  private final GroupCandidateOperations groups;
  private final ObjectProvider<GroupCommittedDelivery> realtime;
  private final ObjectReader requests;
  private final ObjectProvider<CommittedGroupAck> committedAck;

  GroupSendCandidateController(GroupCandidateOperations groups,
      ObjectProvider<GroupCommittedDelivery> realtime, ObjectMapper json,
      ObjectProvider<CommittedGroupAck> committedAck) {
    this.committedAck = committedAck;
    this.groups = groups;
    this.realtime = realtime;
    this.requests = json.readerFor(JsonNode.class)
        .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  }

  @PostMapping(path = "/api/v1/groups/{group}/messages", consumes = "application/json")
  ResponseEntity<Ack> send(Authentication authentication, @PathVariable UUID group, @RequestBody byte[] body) {
    var caller = VerifiedCaller.fromAuthentication(authentication);
    if (caller == null) throw new GroupProblem(401, "UNAUTHENTICATED", "Authentication required");
    Send request;
    try {
      request = parse(requests.readValue(body));
    } catch (IOException malformed) {
      throw invalidRequest();
    }
    var outcome = groups.send(caller, group, request.membershipPeriodId(), request.clientMessageId(), request.body());
    var message = outcome.message();
    try {
      // Only this invocation's fresh commit has an operation-scoped receipt.
      var receipt = outcome.created() ? committedAck.getIfAvailable() : null;
      if (receipt == null) {
        groups.requireDelivery(caller, outcome.membership(), message.messageId());
      } else {
        receipt.requireCurrentSession(caller, outcome, request.clientMessageId());
      }
      return ResponseEntity.status(outcome.created() ? 201 : 200).cacheControl(CacheControl.noStore())
          .body(new Ack(message.messageId(), request.clientMessageId(), message.serverSequence(), true));
    } finally {
      var gateway = realtime.getIfAvailable();
      if (gateway != null) gateway.publishCommittedGroupSend(outcome);
    }
  }

  private static Send parse(JsonNode body) {
    if (!body.isObject() || body.size() != 4 || !body.path("body").isTextual()
        || !"TEXT".equals(body.path("messageType").textValue())) throw invalidRequest();
    return new Send(uuid(body.path("membershipPeriodId")), uuid(body.path("clientMessageId")),
        body.path("body").textValue());
  }

  private static UUID uuid(JsonNode field) {
    if (!field.isTextual()) throw invalidRequest();
    try {
      UUID value = UUID.fromString(field.textValue());
      if (value.toString().equals(field.textValue())) return value;
    } catch (IllegalArgumentException malformed) {
      throw invalidRequest();
    }
    throw invalidRequest();
  }

  private static GroupProblem invalidRequest() {
    return new GroupProblem(400, "INVALID_REQUEST", "Invalid request");
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ResponseEntity<GroupErrors.Error> malformedRequest() {
    return groupError(invalidRequest());
  }

  @ExceptionHandler(GroupProblem.class)
  ResponseEntity<GroupErrors.Error> groupError(GroupProblem problem) {
    return ResponseEntity.status(problem.status).cacheControl(CacheControl.noStore())
        .body(new GroupErrors.Error(problem.code, problem.getMessage(), UUID.randomUUID().toString()));
  }

  private record Send(UUID membershipPeriodId, UUID clientMessageId, String body) {}
  record Ack(UUID messageId, UUID clientMessageId, String serverSequence, boolean persisted) {}
}
