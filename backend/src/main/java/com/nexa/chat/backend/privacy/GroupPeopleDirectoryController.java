package com.nexa.chat.backend.privacy;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexa.chat.backend.groups.GroupContracts.Page;
import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

/** Group picker projection of Contacts with the same invitation authority used by GroupService. */
@RestController
@RequestMapping("/api/v1/groups/people")
@ContactsCandidate
@ConditionalOnProperty(name = {"nexa.groups.people-directory-candidate.enabled",
    "nexa.groups.postgres-directory-candidate.enabled",
    "nexa.groups.relationship-invitations-candidate.enabled"}, havingValue = "true")
final class GroupPeopleDirectoryController {
  private static final Pattern PHONE = Pattern.compile("\\+[1-9][0-9]{1,14}");
  private static final int PAGE_SIZE = 25;
  private final ContactsService contacts;
  private final RelationshipAuthority authority;
  private final TransactionTemplate transaction;

  GroupPeopleDirectoryController(ContactsService contacts, RelationshipAuthority authority,
      PlatformTransactionManager manager) {
    this.contacts = contacts;
    this.authority = authority;
    transaction = new TransactionTemplate(manager);
  }

  @PostMapping("/search")
  ResponseEntity<Page<Person>> search(Authentication authentication,
      @RequestParam(defaultValue = "0") String page, @RequestBody JsonNode body) {
    var actor = caller(authentication);
    int index = page(page);
    if (body == null || !body.isObject() || body.size() != 1 || !body.path("phoneE164").isTextual()
        || !PHONE.matcher(body.path("phoneE164").textValue()).matches()) {
      throw ContactsFailure.INVALID_REQUEST.error();
    }
    return ok(run(actor, () -> {
      var person = contacts.search(actor, body.path("phoneE164").textValue()).person();
      if (!mayInvite(actor, person.id())) throw ContactsFailure.NOT_FOUND.error();
      return new Page<>(index == 0 ? List.of(person(person)) : List.of(), false, index);
    }));
  }

  @GetMapping("/friends")
  ResponseEntity<Page<Person>> friends(Authentication authentication,
      @RequestParam(defaultValue = "0") String page) {
    var actor = caller(authentication);
    int index = page(page);
    return ok(run(actor, () -> {
      var admitted = contacts.friends(actor).stream()
          .filter(person -> mayInvite(actor, person.id()))
          .skip((long) index * PAGE_SIZE).limit(PAGE_SIZE + 1L)
          .map(GroupPeopleDirectoryController::person).toList();
      boolean hasNext = admitted.size() > PAGE_SIZE;
      return new Page<>(hasNext ? admitted.subList(0, PAGE_SIZE) : admitted, hasNext, index);
    }));
  }

  private boolean mayInvite(VerifiedCaller actor, UUID peer) {
    // Contacts' nested transaction keeps its pair locks and account/session fences until
    // this outer transaction commits. These checks use those same canonical locked pairs.
    UUID user = actor.userId();
    var pair = user.toString().compareTo(peer.toString()) < 0
        ? new AccountPair(user, peer) : new AccountPair(peer, user);
    var query = new RelationshipAuthority.Query(pair,
        RelationshipAuthority.Purpose.GROUP_INVITE, null, null);
    return switch (authority.decide(actor, query).verdict()) {
      case ALLOWED -> true;
      case DENIED -> false;
      case UNAVAILABLE -> throw ContactsFailure.UNAVAILABLE.error();
    };
  }

  private <T> T run(VerifiedCaller actor, Supplier<T> work) {
    try {
      return transaction.execute(status -> {
        T result = work.get();
        if (!actor.withinTokenLifetime()) throw ContactsFailure.UNAUTHENTICATED.error();
        return result;
      });
    } catch (DataAccessException | TransactionException failure) {
      throw ContactsFailure.UNAVAILABLE.error();
    }
  }

  private static VerifiedCaller caller(Authentication auth) {
    VerifiedCaller actor = VerifiedCaller.fromAuthentication(auth);
    if (actor == null) throw ContactsFailure.UNAUTHENTICATED.error();
    return actor;
  }

  private static int page(String input) {
    try {
      int value = Integer.parseInt(input);
      if (value >= 0 && value <= 100_000) return value;
    } catch (NumberFormatException ignored) {
      // Use the same response for numeric and non-numeric invalid pages.
    }
    throw ContactsFailure.INVALID_REQUEST.error();
  }

  private static Person person(ContactsService.Person value) {
    return new Person(value.id(), value.displayName(), true);
  }

  private static <T> ResponseEntity<T> ok(T value) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
  }

  @ExceptionHandler(ContactsFailure.Problem.class)
  ResponseEntity<ErrorBody> failure(ContactsFailure.Problem error) {
    return response(error.failure);
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ResponseEntity<ErrorBody> malformed() { return response(ContactsFailure.INVALID_REQUEST); }

  private static ResponseEntity<ErrorBody> response(ContactsFailure failure) {
    return ResponseEntity.status(failure.status).cacheControl(CacheControl.noStore())
        .body(new ErrorBody(failure.code(), failure.message, UUID.randomUUID()));
  }

  record Person(UUID id, String displayName, boolean eligible) {}
  private record ErrorBody(String code, String message, UUID requestId) {}
}
