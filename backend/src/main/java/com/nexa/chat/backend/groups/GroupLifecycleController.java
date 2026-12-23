package com.nexa.chat.backend.groups;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile({"direct-disposable-test","serving-candidate"})
@ConditionalOnProperty(name = {"nexa.groups.lifecycle-candidate.enabled",
    "nexa.groups.membership-period-candidate.enabled",
    "nexa.groups.postgres-directory-candidate.enabled",
    "nexa.auth.postgres-candidate.enabled", "nexa.privacy.postgres-candidate.enabled"},
    havingValue = "true")
@RequestMapping("/api/v1/groups/{group}")
class GroupLifecycleController {
  private final GroupLifecycleService lifecycle;

  GroupLifecycleController(GroupLifecycleService lifecycle) {
    this.lifecycle = lifecycle;
  }

  @GetMapping("/members/{target}/current-period")
  Period currentPeriod(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID group,
      @PathVariable UUID target) {
    return new Period(lifecycle.currentPeriod(principal(jwt), group, target));
  }

  @PostMapping("/membership-periods/{period}/leave")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void leave(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID group, @PathVariable UUID period) {
    lifecycle.leave(principal(jwt), group, period);
  }

  @DeleteMapping("/members/{target}/periods/{period}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void remove(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID group, @PathVariable UUID target,
      @PathVariable UUID period) {
    lifecycle.remove(principal(jwt), group, target, period);
  }

  @PutMapping("/ownership/{operation}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void transfer(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID group, @PathVariable UUID operation,
      @RequestBody Transfer request) {
    lifecycle.transfer(principal(jwt), group, operation, request.targetUserId(), request.targetPeriodId());
  }

  record Transfer(UUID targetUserId, UUID targetPeriodId) {}
  record Period(UUID periodId) {}

  private GroupPrincipal principal(Jwt jwt) {
    try {
      return GroupPrincipal.from(jwt);
    } catch (IllegalArgumentException invalid) {
      throw new GroupProblem(401, "UNAUTHENTICATED", "Invalid user or session identity");
    }
  }
}
