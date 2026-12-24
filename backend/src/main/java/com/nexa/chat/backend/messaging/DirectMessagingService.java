package com.nexa.chat.backend.messaging;

import com.nexa.chat.backend.privacy.PostgresDirectAdmission.Evidence;
import com.nexa.chat.backend.privacy.RelationshipAuthority.GrantKey;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Isolated DIRECT/TEXT persistence. Construction requires a trusted authority adapter. */
public final class DirectMessagingService {
  private static final int MAX_TEXT_BYTES = 16_000;
  private static final int MAX_PAGE_SIZE = 100;
  private static final int MAX_SEND_ATTEMPTS = 3;
  private static final Pattern WHITE_SPACE_ONLY = Pattern.compile("\\p{IsWhite_Space}*");

  /** Opaque caller evidence interpreted by the injected authority. */
  public interface Caller {}

  public interface Authority {
    UUID authenticate(Caller caller);

    // Pair checks run under the transaction-scoped fence and must check current session authority.
    boolean mayOpen(Caller caller, UUID account, AccountPair pair);

    boolean mayDisclose(Caller caller, UUID account, AccountPair pair);

    Admission admission(Caller caller, UUID account, AccountPair pair, UUID originalBinding);
  }

  /** REST-specific policy. Implementations read current owner facts under the caller's C5 locks. */
  interface RestAuthority extends Authority {
    /** Throws a typed denial or outage when the verified session is no longer current. */
    void requireCurrentSession(Caller caller, UUID account);

    default void lockAccounts(Collection<AccountPair> pairs) {}

    boolean mayDiscloseRequested(Caller caller, UUID account, AccountPair pair, Send requested);

    boolean mayDiscloseOriginal(Caller caller, UUID account, AccountPair pair, Message message,
                                UUID storedBinding);

    boolean mayReplayRetired(Caller caller, UUID account, AccountPair pair, Message message,
                             UUID storedBinding);
  }

  public enum Admission {
    ACTIVE, RETIRED, DENIED
  }

  public record AccountPair(UUID low, UUID high) {
    public AccountPair {
      if (low.toString().compareTo(high.toString()) >= 0) {
        throw new IllegalArgumentException("Expected two distinct accounts in PostgreSQL UUID order");
      }
    }

    static AccountPair of(UUID first, UUID second) {
      return first.toString().compareTo(second.toString()) < 0
          ? new AccountPair(first, second) : new AccountPair(second, first);
    }

    boolean contains(UUID account) {
      return low.equals(account) || high.equals(account);
    }
  }

  public record Send(UUID conversationId, UUID clientMessageId, UUID originalBinding, String text, List<UUID> attachments) {
    public Send { attachments = List.copyOf(attachments); }
    public Send(UUID conversationId, UUID clientMessageId, UUID originalBinding, String text) {
      this(conversationId,clientMessageId,originalBinding,text,List.of());
    }
  }

  public record Message(UUID id, UUID conversationId, UUID senderId, UUID clientMessageId,
                        String text, Instant createdAt, long serverSequence,
                        List<MediaSettlement.Item> attachments) {
    public static Message fromStorage(UUID id, UUID conversation, UUID sender, UUID key,
        String payload, Instant created, long sequence, String items) {
      return new Message(id,conversation,sender,key,items == null ? payload : payload.substring(1),
          created,sequence,MediaSettlement.decode(items));
    }
    public Message(UUID id, UUID conversationId, UUID senderId, UUID clientMessageId,
                   String text, Instant createdAt, long serverSequence) {
      this(id,conversationId,senderId,clientMessageId,text,createdAt,serverSequence,List.of());
    }
  }

  record OpenResult(UUID conversationId, boolean created) {}

  enum SendKind { CREATED, REPLAYED, CONFLICT }

  /** Internal transaction proof. Never project this object onto the wire. */
  record SendProof(SendKind kind, DirectMessageStore.StoredMessage original, Evidence evidence) {}

  public record Continuation(long after, long watermark) {}

  public record History(List<Message> messages, long watermark, Continuation next) {}

  public enum Failure {
    DENIED, IDEMPOTENCY_CONFLICT, INVALID_TEXT, SEQUENCE_EXHAUSTED, CONTENTION,
    UNAUTHENTICATED, AUTHORITY_UNAVAILABLE
  }

  public static final class Rejected extends RuntimeException {
    private final Failure failure;

    Rejected(Failure failure) {
      super(failure.name());
      this.failure = failure;
    }

    public Failure failure() {
      return failure;
    }
  }

  private static final class LockSetExpanded extends RuntimeException {}

  private final DirectMessageStore store;
  private final Authority authority;
  private final TransactionTemplate transaction;

  public DirectMessagingService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                                Authority authority) {
    this.store = new DirectMessageStore(jdbc);
    this.authority = Objects.requireNonNull(authority);
    this.transaction = new TransactionTemplate(transactionManager);
    transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
  }

  public UUID open(Caller caller, UUID other) {
    return openOutcome(caller, other, (pair, account, result) -> result).conversationId();
  }

  @FunctionalInterface
  interface OpenProjection<T> {
    T project(AccountPair pair, UUID actor, OpenResult result);
  }

  <T> T openOutcome(Caller caller, UUID other, OpenProjection<T> project) {
    Objects.requireNonNull(other);
    return committed(() -> {
      UUID sender = authenticate(caller);
      AccountPair pair = AccountPair.of(sender, other);
      store.lockAuthority(pair);
      if (authority instanceof RestAuthority rest) rest.requireCurrentSession(caller, sender);
      if (!authority.mayOpen(caller, sender, pair)) {
        throw new Rejected(Failure.DENIED);
      }
      var existing = store.findConversation(pair);
      OpenResult result = existing.isPresent()
          ? new OpenResult(existing.get(), false)
          : new OpenResult(store.createConversation(pair), true);
      return project.project(pair, sender, result);
    });
  }

  public Message send(Caller caller, Send operation) {
    return sendOutcome(caller, operation, null).original().message();
  }

  SendProof sendRest(Caller caller, Send operation) {
    return sendOutcome(caller, operation, (RestAuthority) authority);
  }

  private SendProof sendOutcome(Caller caller, Send operation, RestAuthority rest) {
    return sendOutcome(caller, operation, rest, proof -> {
      if(proof.kind()==SendKind.REPLAYED && store.isLabReply(proof.original().message().id()))
        throw new Rejected(Failure.DENIED);
    });
  }

  // Internal candidate seam. The extension cannot authorize a send or change its outcome.
  SendProof sendAtomic(DirectVerifiedPrincipal actor, Send operation, java.util.function.Consumer<SendProof> extension) {
    if (!(authority instanceof PersistentDirectRestPolicy persistent)) throw new Rejected(Failure.DENIED);
    return sendOutcome(actor, operation, persistent, extension);
  }

  private SendProof sendOutcome(Caller caller, Send operation, RestAuthority rest,
                                java.util.function.Consumer<SendProof> extension) {
    Objects.requireNonNull(operation.conversationId());
    Objects.requireNonNull(operation.clientMessageId());
    Objects.requireNonNull(operation.originalBinding());
    if (operation.attachments().isEmpty() || !"".equals(operation.text())) validateText(operation.text());
    if (!operation.attachments().isEmpty() && !(rest instanceof PersistentDirectRestPolicy))
      throw new Rejected(Failure.DENIED);
    for (int attempt = 0; attempt < MAX_SEND_ATTEMPTS; attempt++) {
      try {
        return committed(() -> {
          var result = sendInTransaction(caller, operation, rest);
          if (result.kind() != SendKind.CONFLICT) extension.accept(result);
          return result;
        });
      } catch (LockSetExpanded retry) {
        // The failed transaction released its locks. Discover the set again in a fresh transaction.
      }
    }
    throw new Rejected(Failure.CONTENTION);
  }

  private SendProof sendInTransaction(Caller caller, Send operation, RestAuthority rest) {
    UUID sender = authenticate(caller);
    UUID clientKey = operation.clientMessageId();
    var memberPair = store.findPair(operation.conversationId()).filter(pair -> pair.contains(sender));
    if (memberPair.isEmpty() && rest != null) rest.requireCurrentSession(caller, sender);
    AccountPair requested = memberPair.orElseThrow(() -> new Rejected(Failure.DENIED));
    AccountPair discovered = store.findMessagePair(sender, clientKey).orElse(requested);

    store.lockAuthority(requested, discovered);
    store.lockClientKey(sender, clientKey);
    var original = store.findMessagePair(sender, clientKey);
    if (original.isPresent() && !original.get().equals(requested)
        && !original.get().equals(discovered)) {
      throw new LockSetExpanded();
    }

    if (rest != null) {
      rest.requireCurrentSession(caller, sender);
      rest.lockAccounts(List.of(requested, original.orElse(requested)));
    }
    var persistent = rest instanceof PersistentDirectRestPolicy policy ? policy : null;
    GrantKey requestedGrant = persistent == null ? null
        : persistent.requireActiveGrant(caller, requested, operation.originalBinding());
    Admission admission = requestedGrant == null
        ? authority.admission(caller, sender, requested, operation.originalBinding()) : Admission.ACTIVE;
    boolean eligible = admission == Admission.ACTIVE || (rest == null && admission == Admission.RETIRED);
    if (!eligible || !(rest == null ? authority.mayDisclose(caller, sender, requested)
        : rest.mayDiscloseRequested(caller, sender, requested, operation))) {
      throw new Rejected(Failure.DENIED);
    }

    if (original.isPresent()) {
      AccountPair originalPair = original.get();
      if (rest == null && !originalPair.equals(requested)
          && !authority.mayDisclose(caller, sender, originalPair)) {
        throw new Rejected(Failure.DENIED);
      }

      var stored = store.findMessage(sender, clientKey).orElseThrow();
      boolean exact = stored.matches(operation);
      if (admission == Admission.RETIRED && !exact) throw new Rejected(Failure.DENIED);
      Evidence evidence = null;
      if (persistent != null) {
        GrantKey originalGrant = persistent.originalGrant(caller, originalPair, stored.message(),
            stored.authorityBinding()).orElseThrow(() -> new Rejected(Failure.DENIED));
        evidence = evidence(operation, stored.message(), requested, originalPair, requestedGrant, originalGrant);
      } else if (rest != null && !rest.mayDiscloseOriginal(caller, sender, originalPair,
          stored.message(), stored.authorityBinding())) {
        throw new Rejected(Failure.DENIED);
      }
      if (exact) return new SendProof(SendKind.REPLAYED, stored, evidence);
      if (rest == null) throw new Rejected(Failure.IDEMPOTENCY_CONFLICT);
      return new SendProof(SendKind.CONFLICT, stored, evidence);
    }

    if (admission != Admission.ACTIVE) {
      throw new Rejected(Failure.DENIED);
    }
    var trace = operation.attachments().isEmpty() ? null :
        new MediaSettlement.Trace(sender, operation, requestedGrant.generation(),
            caller instanceof DirectVerifiedPrincipal principal ? principal.sessionId() : null);
    Supplier<Message> insert = () -> {
      List<MediaSettlement.Item> media = operation.attachments().isEmpty() ? List.of()
          : store.lockMedia(trace);
      long sequence = store.allocateSequence(operation.conversationId())
          .orElseThrow(() -> new Rejected(Failure.SEQUENCE_EXHAUSTED));
      if (!media.isEmpty()) return store.insertMedia(sender,operation,sequence,media,trace);
      return store.insertMessage(sender, operation, sequence);
    };
    Message message = persistent == null ? insert.get()
        : persistent.create(caller, requested, operation, requestedGrant, insert);
    return new SendProof(SendKind.CREATED, new DirectMessageStore.StoredMessage(message, operation.originalBinding()),
        persistent == null ? null : evidence(operation, message, requested, requested, requestedGrant, requestedGrant));
  }

  private static Evidence evidence(Send request, Message message, AccountPair requested, AccountPair original,
                                   GrantKey requestedGrant, GrantKey originalGrant) {
    return new Evidence(requested, original, request.conversationId(), message.conversationId(),
        message.id(), request.clientMessageId(), request.originalBinding(), originalGrant, requestedGrant);
  }

  public History history(Caller caller, UUID conversationId, Continuation page, int size) {
    if (size < 1 || size > MAX_PAGE_SIZE) {
      throw new IllegalArgumentException("Page size must be between 1 and " + MAX_PAGE_SIZE);
    }
    return committed(() -> {
      UUID account = authenticate(caller);
      AccountPair pair = requireMemberPair(conversationId, account);
      store.lockAuthority(pair);
      if (!authority.mayDisclose(caller, account, pair)) {
        throw new Rejected(Failure.DENIED);
      }
      long committedWatermark = store.watermark(conversationId);
      long watermark = page == null ? committedWatermark : page.watermark();
      long after = page == null ? 0 : page.after();
      if (after < 0 || after > watermark || watermark > committedWatermark) {
        throw new IllegalArgumentException("Invalid history continuation");
      }
      var rows = store.history(conversationId, after, watermark, size + 1);
      if (rows.size() <= size) {
        return new History(List.copyOf(rows), watermark, null);
      }
      return new History(List.copyOf(rows.subList(0, size)), watermark,
          new Continuation(rows.get(size - 1).serverSequence(), watermark));
    });
  }

  private UUID authenticate(Caller caller) {
    UUID account = authority.authenticate(caller);
    if (account == null) {
      throw new Rejected(Failure.DENIED);
    }
    return account;
  }

  private AccountPair requireMemberPair(UUID conversationId, UUID account) {
    return store.findPair(conversationId).filter(pair -> pair.contains(account))
        .orElseThrow(() -> new Rejected(Failure.DENIED));
  }

  private <T> T committed(Supplier<T> operation) {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("DIRECT operation must own the commit boundary");
    }
    return transaction.execute(status -> {
      store.limitLockWait();
      return operation.get();
    });
  }

  private static void validateText(String text) {
    if (text == null || text.length() > MAX_TEXT_BYTES || text.indexOf(0) >= 0
        || !StandardCharsets.UTF_8.newEncoder().canEncode(text)
        || text.getBytes(StandardCharsets.UTF_8).length > MAX_TEXT_BYTES
        || WHITE_SPACE_ONLY.matcher(text).matches()) {
      throw new Rejected(Failure.INVALID_TEXT);
    }
  }
}
