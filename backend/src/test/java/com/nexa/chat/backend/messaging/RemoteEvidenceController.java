package com.nexa.chat.backend.messaging;

import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import com.nexa.chat.backend.messaging.RecipientProgress.Target;

@RestController
@org.springframework.context.annotation.Profile("direct-disposable-test")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
    name="nexa.test.acceleration.enabled",havingValue="true")
final class RemoteEvidenceController {
  private final InboxHost host;
  RemoteEvidenceController(org.springframework.jdbc.core.JdbcTemplate db,
      org.springframework.transaction.PlatformTransactionManager manager,
      com.nexa.chat.backend.security.TransactionSessionFence sessions,
      com.nexa.chat.backend.groups.GroupMessageMembershipFence groups) throws Exception {
    host=new InboxHost(db,manager,sessions,groups,java.time.Clock.systemUTC(),
        javax.crypto.KeyGenerator.getInstance("HmacSHA256").generateKey(),java.time.Duration.ofMinutes(1));
  }

  @GetMapping("/__test/acceleration/{room}/{lineage}/{revision}/{message}")
  org.springframework.http.ResponseEntity<?> evidence(Authentication auth,@PathVariable UUID room,
      @PathVariable UUID lineage,@PathVariable long revision,@PathVariable UUID message) {
    var target=new Target(room,lineage,revision);
    var progress=new RecipientProgress(host);
    var response=Map.of("reaction",new Reactions(host).history(auth,target,message).revision(),
        "events",new PremiumEvents(host).pending(auth,target,0).stream()
            .filter(e->e.message().equals(message)).map(PremiumEvents.Delivery::eventId).toList(),
        "receipts",progress.reconcile(auth,target,List.of(message)).stream()
            .map(RecipientProgress.Receipt::kind).sorted().toList());
    return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(response);
  }

  @ExceptionHandler(DirectRestErrors.Failure.class)
  org.springframework.http.ResponseEntity<?> error(DirectRestErrors.Failure failure) {return failure.error().response();}
}
