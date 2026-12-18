package com.nexa.chat.backend.groups;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile({"direct-disposable-test","serving-candidate"})
@ConditionalOnProperty(name = {"nexa.messaging.group-candidate.enabled",
    "nexa.groups.membership-period-candidate.enabled",
    "nexa.messaging.group-history-candidate.enabled"}, havingValue = "true")
class GroupHistoryCandidateController {
  private final GroupCandidateOperations groups;

  GroupHistoryCandidateController(GroupCandidateOperations groups) {
    this.groups = groups;
  }

  @GetMapping("/api/v1/groups/{group}/membership-authority")
  ResponseEntity<Authority> authority(Authentication authentication, @PathVariable UUID group) {
    var caller = VerifiedCaller.fromAuthentication(authentication);
    if (caller == null) throw new GroupProblem(401, "UNAUTHENTICATED", "Authentication required");
    var membership = groups.resolveMembership(caller, group);
    Long cutoff = membership.firstVisibleSequence();
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(new Authority(membership.conversationId(), membership.actorId(), membership.periodId(),
            Long.toString(membership.eligibilityEpoch()), Long.toString(membership.visibilityRevision()),
            cutoff == null ? null : cutoff.toString(), caller.sessionId(), membership.periodId(),
            "ACTIVE", membership.role(), cutoff != null));
  }

  @GetMapping("/api/v1/groups/{group}/messages")
  ResponseEntity<History> history(Authentication authentication, @PathVariable UUID group,
      @RequestParam(defaultValue = "50") int limit, @RequestParam(required = false) String cursor) {
    var caller = VerifiedCaller.fromAuthentication(authentication);
    if (caller == null) throw new GroupProblem(401, "UNAUTHENTICATED", "Authentication required");
    var page = groups.history(caller, group, limit, cursor);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(new History(page.items(), page.nextCursor()));
  }

  @ExceptionHandler(GroupProblem.class)
  ResponseEntity<GroupErrors.Error> groupError(GroupProblem problem) {
    return ResponseEntity.status(problem.status).cacheControl(CacheControl.noStore())
        .body(new GroupErrors.Error(problem.code, problem.getMessage(), UUID.randomUUID().toString()));
  }

  record History(List<GroupCandidateOperations.Message> items,
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
      String nextCursor) {}

  record Authority(UUID conversationId, UUID accountId, UUID membershipPeriodId,
      String eligibilityEpoch, String visibilityRevision,
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
      String firstVisibleSequence, UUID sessionId, UUID membershipGeneration,
      String status, String role, boolean historyAvailable) {}
}
