package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRestErrors.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@org.springframework.context.annotation.Profile("serving-candidate & !direct-disposable-test & !prod & !production")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
    name="nexa.premium.read-receipt.enabled",havingValue="true")
@RequestMapping("/api/v1/conversations/{room}/messages/{message}")
final class ServingReceipts {
  final PremiumEvents events;
  private final RecipientProgress progress;

  ServingReceipts(InboxCandidateController inbox) {
    var host=java.util.Objects.requireNonNull(inbox.host());
    host.storage().queryForList("select recorded_at from premium_recipient_receipt where false");
    events=new PremiumEvents(host);
    progress=new RecipientProgress(host);
  }

  static RecipientProgress.Target scope(HttpServletRequest req,String room) {
    if (req.getHeader("X-Membership-Period")!=null) throw INVALID_REQUEST.failure();
    return PremiumLab.target(room,PremiumTrialAdapter.header(req,"X-Direct-Authority"),
        PremiumTrialAdapter.header(req,"X-Visibility-Revision"));
  }

  private static void empty(HttpServletRequest req) throws java.io.IOException {
    if (req.getQueryString()!=null || req.getInputStream().read()!=-1) throw INVALID_REQUEST.failure();
  }

  @PutMapping("/delivery")
  ResponseEntity<?> delivery(Authentication auth,@PathVariable String room,@PathVariable String message,
      HttpServletRequest req) throws java.io.IOException {
    empty(req);
    progress.acknowledgeDirectDelivery(auth,scope(req,room),DirectRestContracts.canonicalUuid(message,INVALID_REQUEST));
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  @GetMapping("/receipt")
  ResponseEntity<?> receipt(Authentication auth,@PathVariable String room,@PathVariable String message,
      HttpServletRequest req) throws java.io.IOException {
    empty(req);
    var evidence=events.evidence(auth,scope(req,room),DirectRestContracts.canonicalUuid(message,INVALID_REQUEST));
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(evidence);
  }

  @ExceptionHandler(Failure.class)
  ResponseEntity<?> denied(Failure error) { return error.error().response(); }

  @ExceptionHandler(org.springframework.dao.DataAccessException.class)
  ResponseEntity<?> unavailable() { return AUTHORITY_UNAVAILABLE.response(); }
}
