package com.nexa.chat.backend.messaging;

import com.nexa.chat.backend.messaging.DirectMessagingService.Admission;
import com.nexa.chat.backend.messaging.DirectMessagingService.Authority;
import com.nexa.chat.backend.messaging.DirectMessagingService.Caller;
import com.nexa.chat.backend.messaging.DirectMessagingService.Message;
import com.nexa.chat.backend.messaging.DirectMessagingService.Send;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Isolated send boundary. Its authority adapter must participate in the DIRECT pair fence. */
public final class DirectResponseAdmission {
  public enum Failure {
    DENIED, UNAUTHENTICATED, AUTHORITY_UNAVAILABLE
  }

  public static final class Rejected extends RuntimeException {
    private final Failure failure;

    private Rejected(Failure failure) {
      super(failure.name());
      this.failure = failure;
    }

    public Failure failure() {
      return failure;
    }
  }

  private final DirectMessagingService storage;
  private final DirectMessageStore store;
  private final Authority authority;
  private final TransactionTemplate admission;
  private final java.util.function.Consumer<Send> beforeConflictAdmission;

  public DirectResponseAdmission(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                                 Authority authority) {
    this(jdbc, transactionManager, authority, operation -> {});
  }

  DirectResponseAdmission(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                          Authority authority, java.util.function.Consumer<Send> beforeConflictAdmission) {
    this.beforeConflictAdmission = Objects.requireNonNull(beforeConflictAdmission);
    this.authority = Objects.requireNonNull(authority);
    this.storage = new DirectMessagingService(jdbc, transactionManager, authority);
    this.store = new DirectMessageStore(jdbc);
    this.admission = new TransactionTemplate(transactionManager);
    admission.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    admission.setTimeout(10);
  }

  public Message send(Caller caller, Send operation) {
    // Storage owns its commit and rejects an ambient transaction.
    Message committed = storage.send(caller, operation);
    try {
      return admission.execute(status -> admitCommitted(caller, operation, committed));
    } catch (Rejected denied) {
      throw denied;
    } catch (RuntimeException unavailable) {
      // Keep adapter, database, and commit diagnostics out of the caller-visible result.
      throw new Rejected(Failure.AUTHORITY_UNAVAILABLE);
    }
  }

  record AdmittedSend(Message message, boolean replay) {}

  AdmittedSend sendRest(Caller caller, Send operation) {
    return sendRest(caller, operation, message -> {});
  }

  // Internal notification only. Storage has committed before this callback runs.
  AdmittedSend sendRest(Caller caller, Send operation, java.util.function.Consumer<Message> onCreated) {
    if (!(authority instanceof DirectMessagingService.RestAuthority rest)) {
      throw new Rejected(Failure.AUTHORITY_UNAVAILABLE);
    }
    var proof = storage.sendRest(caller, operation);
    if (proof.kind() == DirectMessagingService.SendKind.CREATED) onCreated.accept(proof.original().message());
    try {
      if (proof.kind() == DirectMessagingService.SendKind.CONFLICT) beforeConflictAdmission.accept(operation);
      if (rest instanceof PersistentDirectRestPolicy persistent) {
        switch (persistent.admit(caller, operation, proof)) {
          case ALLOWED -> {}
          case DENIED -> throw new Rejected(Failure.DENIED);
          case UNAUTHENTICATED -> throw new Rejected(Failure.UNAUTHENTICATED);
          case UNAVAILABLE -> throw new Rejected(Failure.AUTHORITY_UNAVAILABLE);
        }
      } else {
        admission.executeWithoutResult(status -> admitRest(caller, operation, proof, rest));
      }
    } catch (Rejected denied) {
      throw denied;
    } catch (DirectMessagingService.Rejected denied) {
      throw new Rejected(switch (denied.failure()) {
        case UNAUTHENTICATED -> Failure.UNAUTHENTICATED;
        case DENIED -> Failure.DENIED;
        default -> Failure.AUTHORITY_UNAVAILABLE;
      });
    } catch (RuntimeException unavailable) {
      throw new Rejected(Failure.AUTHORITY_UNAVAILABLE);
    }
    return switch (proof.kind()) {
      case CREATED -> new AdmittedSend(proof.original().message(), false);
      case REPLAYED -> new AdmittedSend(proof.original().message(), true);
      case CONFLICT -> throw new DirectMessagingService.Rejected(
          DirectMessagingService.Failure.IDEMPOTENCY_CONFLICT);
    };
  }

  private void admitRest(Caller caller, Send operation, DirectMessagingService.SendProof proof,
                         DirectMessagingService.RestAuthority rest) {
    store.limitLockWait();
    Message original = proof.original().message();
    UUID sender = rest.authenticate(caller);
    if (!original.senderId().equals(sender)) throw new Rejected(Failure.DENIED);
    var requestedPair = store.findPair(operation.conversationId())
        .filter(pair -> pair.contains(sender)).orElseThrow(() -> new Rejected(Failure.DENIED));
    var originalPair = store.findPair(original.conversationId())
        .filter(pair -> pair.contains(sender)).orElseThrow(() -> new Rejected(Failure.DENIED));
    store.lockAuthority(requestedPair, originalPair);
    store.lockClientKey(sender, operation.clientMessageId());
    rest.requireCurrentSession(caller, sender);
    rest.lockAccounts(List.of(requestedPair, originalPair));

    var stored = store.findMessage(sender, operation.clientMessageId())
        .orElseThrow(() -> new Rejected(Failure.DENIED));
    boolean exact = stored.matches(operation);
    boolean validProof = switch (proof.kind()) {
      case CREATED, REPLAYED -> exact;
      case CONFLICT -> !exact;
    };
    if (!stored.equals(proof.original()) || !validProof
        || rest.admission(caller, sender, requestedPair, operation.originalBinding()) != Admission.ACTIVE
        || !rest.mayDiscloseRequested(caller, sender, requestedPair, operation)) {
      throw new Rejected(Failure.DENIED);
    }

    // A conflict may refer to a different conversation or grant from the requested scope.
    if (proof.kind() == DirectMessagingService.SendKind.CONFLICT
        && rest.admission(caller, sender, originalPair, stored.authorityBinding()) != Admission.ACTIVE) {
      throw new Rejected(Failure.DENIED);
    }
    if (!rest.mayDiscloseOriginal(caller, sender, originalPair, original, stored.authorityBinding())) {
      throw new Rejected(Failure.DENIED);
    }
  }

  private Message admitCommitted(Caller caller, Send operation, Message committed) {
    store.limitLockWait();
    var pair = store.findPair(committed.conversationId())
        .orElseThrow(() -> new Rejected(Failure.DENIED));
    store.lockAuthority(pair);

    UUID sender = authority.authenticate(caller);
    if (!committed.senderId().equals(sender) || !pair.contains(sender)) {
      throw new Rejected(Failure.DENIED);
    }

    Admission current = authority.admission(caller, sender, pair, operation.originalBinding());
    if ((current != Admission.ACTIVE && current != Admission.RETIRED)
        || !authority.mayDisclose(caller, sender, pair)) {
      throw new Rejected(Failure.DENIED);
    }

    var stored = store.findMessage(sender, operation.clientMessageId())
        .orElseThrow(() -> new Rejected(Failure.DENIED));
    if (!stored.message().equals(committed)
        || !stored.authorityBinding().equals(operation.originalBinding())) {
      throw new Rejected(Failure.DENIED);
    }
    return stored.message();
  }
}
