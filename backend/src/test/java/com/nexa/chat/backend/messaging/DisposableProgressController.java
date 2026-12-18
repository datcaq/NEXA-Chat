package com.nexa.chat.backend.messaging;

import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Not packaged in the JAR. These laboratory routes are not a client contract. */
@RestController
@org.springframework.context.annotation.Profile("direct-disposable-test")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
    name="nexa.test.progress.enabled", havingValue="true")
final class DisposableProgressController extends ProgressRoutes {
  DisposableProgressController(InboxCandidateController controller) { super(controller.host()); }
  @Override boolean initializeFromFirstVisiblePrefix() { return true; }

  @PutMapping("/__test/progress/{conversation}/{lineage}/{visibility}/delivery/{message}")
  ResponseEntity<Void> acknowledge(Authentication auth, @PathVariable UUID conversation,
      @PathVariable UUID lineage, @PathVariable long visibility, @PathVariable UUID message) {
    var target = new RecipientProgress.Target(conversation,lineage,visibility);
    service.acknowledgeDelivery(auth,target,message);
    if (!service.reconcile(auth,target,List.of(message)).contains(new RecipientProgress.Receipt(message,"DELIVERED")))
      throw DirectRestErrors.NOT_FOUND.failure();
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  @GetMapping("/__test/progress/{conversation}/{lineage}/{visibility}/history/{message}")
  ResponseEntity<?> history(Authentication auth, @PathVariable UUID conversation,
      @PathVariable UUID lineage, @PathVariable long visibility, @PathVariable UUID message) {
    var target = new RecipientProgress.Target(conversation,lineage,visibility);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(service.reconcile(auth,target,List.of(message)));
  }

  @GetMapping("/__test/progress/inbox")
  ResponseEntity<?> inbox(Authentication auth, @RequestParam InboxPages.Filter filter) {
    var page = host.progressPage(auth,filter,20,null);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
        new InboxCandidateController.Page(page.items().stream().map(InboxCandidateController.Item::from).toList(),
            page.next(),page.revision()));
  }
}
