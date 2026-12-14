package com.nexa.chat.backend.groups;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.fasterxml.jackson.databind.JsonNode;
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
@Profile("direct-disposable-test")
@ConditionalOnProperty(name = {"nexa.messaging.group-candidate.enabled",
    "nexa.groups.membership-period-candidate.enabled",
    "nexa.messaging.group-send-candidate.enabled"}, havingValue = "true")
class GroupSendCandidateController {
  private final GroupCandidateOperations groups;
  private final ObjectProvider<GroupCommittedDelivery> realtime;

  GroupSendCandidateController(GroupCandidateOperations groups,
      ObjectProvider<GroupCommittedDelivery> realtime) {
    this.groups = groups;
    this.realtime = realtime;
  }

  @PostMapping("/api/v1/groups/{group}/messages")
  ResponseEntity<Ack> send(Authentication authentication, @PathVariable UUID group, @RequestBody JsonNode body) {
    var caller = VerifiedCaller.fromAuthentication(authentication);
    if (caller == null) throw new GroupProblem(401, "UNAUTHENTICATED", "Authentication required");
    Send request = parse(body);
    var outcome = groups.send(caller, group, request.membershipPeriodId(), request.clientMessageId(), request.body());
    var message = outcome.message();
    try {
      groups.requireDelivery(caller, outcome.membership(), message.messageId());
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
