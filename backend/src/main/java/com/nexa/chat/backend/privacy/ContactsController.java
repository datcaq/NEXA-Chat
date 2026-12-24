package com.nexa.chat.backend.privacy;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/contacts")
@ContactsCandidate
final class ContactsController {
  private static final Pattern E164 = Pattern.compile("\\+[1-9][0-9]{1,14}");
  private final ContactsService service;

  ContactsController(ContactsService service) { this.service = service; }

  @PostMapping("/search")
  ResponseEntity<?> search(Authentication auth, @RequestBody JsonNode input) {
    var actor = caller(auth);
    String phone = field(input, 1, "phoneE164");
    if (!E164.matcher(phone).matches()) throw ContactsFailure.INVALID_REQUEST.error();
    return ok(service.search(actor, phone));
  }

  @PostMapping("/friend-requests")
  ResponseEntity<?> send(Authentication auth, @RequestBody JsonNode input) {
    return ok(service.send(caller(auth), uuid(field(input, 2, "recipientId")),
        uuid(field(input, 2, "operationId"))));
  }

  @GetMapping("/friend-requests/incoming")
  ResponseEntity<?> inbox(Authentication auth) { return ok(service.inbox(caller(auth))); }

  @PostMapping("/friend-requests/{id}/accept")
  ResponseEntity<?> accept(Authentication auth, @PathVariable String id) {
    return ok(service.resolve(caller(auth), uuid(id), true));
  }

  @PostMapping("/friend-requests/{id}/reject")
  ResponseEntity<?> reject(Authentication auth, @PathVariable String id) {
    return ok(service.resolve(caller(auth), uuid(id), false));
  }

  @GetMapping("/avatars/{ref}")
  ResponseEntity<?> avatar(Authentication auth,@PathVariable String ref) {
    var actor=caller(auth);
    if(!PeerAvatar.optedIn()) throw ContactsFailure.NOT_FOUND.error();
    var image=service.avatar(actor,ref);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .contentType(org.springframework.http.MediaType.parseMediaType(image.mime()))
        .header("X-Content-Type-Options","nosniff").body(image.bytes());
  }

  @GetMapping("/friends")
  ResponseEntity<?> friends(Authentication auth) { return ok(service.friends(caller(auth))); }

  @ExceptionHandler(ContactsFailure.Problem.class)
  ResponseEntity<?> error(ContactsFailure.Problem error) { return failure(error.failure); }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ResponseEntity<?> malformed() { return failure(ContactsFailure.INVALID_REQUEST); }

  private static ResponseEntity<?> failure(ContactsFailure problem) {
    return ResponseEntity.status(problem.status).cacheControl(CacheControl.noStore())
        .body(new ErrorBody(problem.code(), problem.message, UUID.randomUUID()));
  }

  private static ResponseEntity<?> ok(Object body) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
  }

  private static VerifiedCaller caller(Authentication auth) {
    var caller = VerifiedCaller.fromAuthentication(auth);
    if (caller == null) throw ContactsFailure.UNAUTHENTICATED.error();
    return caller;
  }

  private static String field(JsonNode input, int fields, String name) {
    if (!input.isObject() || input.size() != fields || !input.path(name).isTextual()) {
      throw ContactsFailure.INVALID_REQUEST.error();
    }
    return input.path(name).textValue();
  }

  private static UUID uuid(String value) {
    try {
      UUID uuid = UUID.fromString(value);
      if (uuid.toString().equals(value)) return uuid;
    } catch (IllegalArgumentException malformed) {
      // Use the same generic response as other invalid request values.
    }
    throw ContactsFailure.INVALID_REQUEST.error();
  }

  private record ErrorBody(String code, String message, UUID requestId) {}
}
