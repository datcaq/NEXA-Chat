package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRestErrors.*;

import com.nexa.chat.backend.messaging.DirectMessageStore.SequenceInterval;
import com.nexa.chat.backend.messaging.DirectMessagingController.OpenOutcome;
import com.nexa.chat.backend.messaging.DirectMessagingController.SendOutcome;
import com.nexa.chat.backend.messaging.DirectMessagingService.*;
import com.nexa.chat.backend.messaging.DirectRestContracts.*;
import com.nexa.chat.backend.messaging.DirectRestCursor.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** TV2 Operations adapter. The host must supply approved persistent policy and cursor keys. */
final class DirectRestOperations implements DirectMessagingController.Operations {
  private static final int MAX_LIST_CANDIDATES = 1024;

  interface Policy extends RestAuthority {
    /** Runs inside the canonical open transaction after the conversation exists. */
    Optional<UUID> issueForOpen(DirectVerifiedPrincipal actor, AccountPair pair, UUID conversation);

    /** An empty result conceals the row, including lack of an active grant for this projection. */
    Optional<Metadata> metadata(DirectVerifiedPrincipal actor, AccountPair pair, UUID conversation);

    Optional<VisibleHistory> history(DirectVerifiedPrincipal actor, AccountPair pair, UUID conversation,
                                    long watermark);
  }

  record Metadata(UUID activeGrant, String visiblePeerTitle, Instant visibleUpdatedAt, String avatarRef) {
    Metadata(UUID grant,String title,Instant time) { this(grant,title,time,null); }
    Metadata {
      Objects.requireNonNull(activeGrant);
      Objects.requireNonNull(visibleUpdatedAt);
    }
  }

  record VisibleHistory(long revision, List<SequenceInterval> intervals) {
    VisibleHistory {
      if (revision < 0) throw new IllegalArgumentException("Invalid history revision");
      intervals = List.copyOf(intervals);
    }
  }

  private final DirectMessageStore store;
  private final DirectMessagingService storage;
  private final DirectResponseAdmission responses;
  private final TransactionTemplate reads;
  private final Policy policy;
  private final DirectRestCursor cursors;

  DirectRestOperations(JdbcTemplate jdbc, PlatformTransactionManager transactions, Policy policy,
                       DirectRestCursor cursors) {
    this(jdbc, transactions, policy, cursors, operation -> {});
  }

  DirectRestOperations(JdbcTemplate jdbc, PlatformTransactionManager transactions, Policy policy,
                       DirectRestCursor cursors, java.util.function.Consumer<Send> beforeConflictAdmission) {
    this.policy = Objects.requireNonNull(policy);
    this.cursors = Objects.requireNonNull(cursors);
    store = new DirectMessageStore(jdbc);
    storage = new DirectMessagingService(jdbc, transactions, policy);
    responses = new DirectResponseAdmission(jdbc, transactions, policy, beforeConflictAdmission);
    reads = new TransactionTemplate(transactions);
    reads.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    reads.setTimeout(10);
  }

  private record Opened(OpenResult result, AccountPair pair, UUID grant) {}

  @Override
  public OpenOutcome open(DirectVerifiedPrincipal actor, UUID peerUserId) {
    Opened opened = storageCall(() -> storage.openOutcome(actor, peerUserId, (pair, account, result) -> {
      UUID grant = policy.issueForOpen(actor, pair, result.conversationId())
          .orElseThrow(NOT_FOUND::failure);
      return new Opened(result, pair, grant);
    }));
    return readCommitted(() -> {
      var pair = opened.pair();
      var id = opened.result().conversationId();
      store.lockAuthority(pair);
      policy.requireCurrentSession(actor, actor.userId());
      var metadata = policy.metadata(actor, pair, id)
          .filter(value -> value.activeGrant().equals(opened.grant())).orElseThrow(NOT_FOUND::failure);
      return new OpenOutcome(conversation(actor, store.directRow(id).orElseThrow(NOT_FOUND::failure),
          metadata), opened.result().created());
    });
  }

  @Override
  public SendOutcome sendWithFinalAdmission(DirectVerifiedPrincipal actor, UUID conversationId,
                                            UUID originalAuthority, TextRequest request) {
    return sendWithFinalAdmission(actor, conversationId, originalAuthority, request, message -> {});
  }

  SendOutcome sendWithFinalAdmission(DirectVerifiedPrincipal actor, UUID conversationId,
                                     UUID originalAuthority, TextRequest request,
                                     java.util.function.Consumer<Message> onCreated) {
    var operation = new Send(conversationId, request.clientMessageId(), originalAuthority, request.body(),request.attachments());
    var outcome = storageCall(() -> responses.sendRest(actor, operation, onCreated));
    return new SendOutcome(new SendResult(text(outcome.message())), outcome.replay());
  }

  @Override
  public Conversation get(DirectVerifiedPrincipal actor, UUID conversationId) {
    return readCommitted(() -> {
      var row = store.directRow(conversationId).filter(value -> value.pair().contains(actor.userId()));
      row.ifPresent(value -> store.lockAuthority(value.pair()));
      policy.requireCurrentSession(actor, actor.userId());
      var member = row.orElseThrow(NOT_FOUND::failure);
      return conversation(actor, member, policy.metadata(actor, member.pair(), conversationId)
          .orElseThrow(NOT_FOUND::failure));
    });
  }

  @Override
  public Page<Conversation> list(DirectVerifiedPrincipal actor, PageRequest page) {
    var scope = scope(actor, page, null);
    long expiry = cursors.firstExpiry();
    // The list has no conversation ACL. Authenticate first in an independent transaction so
    // decoding cannot expose cursor errors to a rejected session or invert the C5 lock order.
    if (page.cursor() != null) {
      readCommitted(() -> {
        policy.requireCurrentSession(actor, actor.userId());
        return null;
      });
    }
    Decoded cursor = page.cursor() == null ? null : cursors.open(scope, page.cursor());
    UUID after = cursor == null ? null : ((ListBoundary) cursor.boundary()).after();
    return readCommitted(() -> {
      var candidates = store.directCandidates(actor.userId(), after, MAX_LIST_CANDIDATES + 1);
      var bounded = candidates.subList(0, Math.min(candidates.size(), MAX_LIST_CANDIDATES));
      store.lockAuthority(bounded);
      policy.requireCurrentSession(actor, actor.userId());
      policy.lockAccounts(bounded.stream().map(DirectMessageStore.DirectRow::pair).toList());
      var items = new ArrayList<Conversation>();
      for (var row : bounded) {
        policy.metadata(actor, row.pair(), row.id())
            .ifPresent(metadata -> items.add(conversation(actor, row, metadata)));
        if (items.size() > page.limit()) {
          var visible = items.subList(0, page.limit());
          return new Page<>(visible, cursors.seal(scope, new ListBoundary(visible.getLast().id()),
              cursor == null ? expiry : cursor.expiry()));
        }
      }
      if (candidates.size() > bounded.size()) throw AUTHORITY_UNAVAILABLE.failure();
      return new Page<>(items, null);
    });
  }

  @Override
  public Page<TextMessage> history(DirectVerifiedPrincipal actor, UUID conversationId, PageRequest page) {
    var scope = scope(actor, page, conversationId);
    return readCommitted(() -> {
      var pair = store.findPair(conversationId).filter(value -> value.contains(actor.userId()));
      pair.ifPresent(store::lockAuthority);
      policy.requireCurrentSession(actor, actor.userId());
      var memberPair = pair.orElseThrow(NOT_FOUND::failure);
      long committed = store.watermark(conversationId);
      var visible = policy.history(actor, memberPair, conversationId, committed)
          .orElseThrow(NOT_FOUND::failure);
      Decoded cursor = page.cursor() == null ? null : cursors.open(scope, page.cursor());
      long watermark = committed;
      Long before = null;
      if (cursor != null) {
        var boundary = (HistoryBoundary) cursor.boundary();
        boundary.requireCurrentRevision(visible.revision());
        watermark = boundary.watermark();
        before = boundary.before();
        if (watermark > committed) throw AUTHORITY_UNAVAILABLE.failure();
      }
      var rows = store.newestVisible(conversationId, watermark, before, page.limit() + 1,
          visible.intervals());
      var selected = rows.subList(0, Math.min(rows.size(), page.limit()));
      String next = rows.size() > selected.size()
          ? cursors.seal(scope, new HistoryBoundary(visible.revision(), watermark,
              selected.getLast().serverSequence()), cursor == null ? cursors.firstExpiry() : cursor.expiry())
          : null;
      return new Page<>(selected.reversed().stream().map(DirectRestOperations::text).toList(), next);
    });
  }

  UUID subscribeSocket(DirectVerifiedPrincipal actor, UUID conversation, Supplier<UUID> register) {
    return readCommitted(() -> {
      var pair = store.findPair(conversation).filter(value -> value.contains(actor.userId()))
          .orElseThrow(NOT_FOUND::failure);
      store.lockAuthority(pair);
      policy.requireCurrentSession(actor, actor.userId());
      policy.metadata(actor, pair, conversation).orElseThrow(NOT_FOUND::failure);
      return register.get();
    });
  }

  void requireSocketSession(DirectVerifiedPrincipal actor, Runnable eligibility) {
    readCommitted(() -> {
      if (actor.expiresAt() == null || !Instant.now().isBefore(actor.expiresAt())) {
        throw UNAUTHENTICATED.failure();
      }
      policy.requireCurrentSession(actor, actor.userId());
      eligibility.run();
      if (!Instant.now().isBefore(actor.expiresAt())) throw UNAUTHENTICATED.failure();
      return null;
    });
  }

  /** The callback must only perform a bounded local handoff, never network I/O. */
  void admitLive(DirectVerifiedPrincipal actor, Message message, Runnable handoff) {
    readCommitted(() -> {
      var conversation = message.conversationId();
      var pair = store.findPair(conversation).filter(value -> value.contains(actor.userId()))
          .orElseThrow(NOT_FOUND::failure);
      store.lockAuthority(pair);
      if (actor.expiresAt() == null || !Instant.now().isBefore(actor.expiresAt())) {
        throw UNAUTHENTICATED.failure();
      }
      policy.requireCurrentSession(actor, actor.userId());
      var visible = policy.history(actor, pair, conversation, store.watermark(conversation))
          .orElseThrow(NOT_FOUND::failure);
      boolean disclosed = store.newestVisible(conversation, message.serverSequence(), null, 1,
          visible.intervals()).stream().anyMatch(message::equals);
      if (!disclosed) throw NOT_FOUND.failure();
      handoff.run();
      return null;
    });
  }

  private <T> T readCommitted(Supplier<T> work) {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw AUTHORITY_UNAVAILABLE.failure();
    }
    try {
      return reads.execute(status -> {
        store.limitLockWait();
        return work.get();
      });
    } catch (DirectMessagingService.Rejected rejected) {
      throw map(rejected).failure();
    } catch (DataAccessException | TransactionException unavailable) {
      throw AUTHORITY_UNAVAILABLE.failure();
    }
  }

  private static <T> T storageCall(Supplier<T> work) {
    try {
      return work.get();
    } catch (DirectResponseAdmission.Rejected denied) {
      throw switch (denied.failure()) {
        case DENIED -> NOT_FOUND.failure();
        case UNAUTHENTICATED -> UNAUTHENTICATED.failure();
        case AUTHORITY_UNAVAILABLE -> AUTHORITY_UNAVAILABLE.failure();
      };
    } catch (DirectMessagingService.Rejected rejected) {
      throw map(rejected).failure();
    } catch (DataAccessException | TransactionException unavailable) {
      throw UNAVAILABLE.failure();
    }
  }

  private static DirectRestErrors map(DirectMessagingService.Rejected rejected) {
    return switch (rejected.failure()) {
      case DENIED -> NOT_FOUND;
      case UNAUTHENTICATED -> UNAUTHENTICATED;
      case IDEMPOTENCY_CONFLICT -> IDEMPOTENCY_CONFLICT;
      case INVALID_TEXT -> VALIDATION_ERROR;
      case AUTHORITY_UNAVAILABLE -> AUTHORITY_UNAVAILABLE;
      case CONTENTION, SEQUENCE_EXHAUSTED -> UNAVAILABLE;
    };
  }

  private static Scope scope(DirectVerifiedPrincipal actor, PageRequest page, UUID conversation) {
    return new Scope(actor.userId(), actor.sessionId(), page.limit(), conversation);
  }

  private static Conversation conversation(DirectVerifiedPrincipal actor,
      DirectMessageStore.DirectRow row, Metadata metadata) {
    var peer = row.pair().low().equals(actor.userId()) ? row.pair().high() : row.pair().low();
    String title = metadata.visiblePeerTitle();
    if (title == null || title.isBlank() || title.codePointCount(0, title.length()) > 120) {
      title = "Direct chat";
    }
    Instant updated = metadata.visibleUpdatedAt();
    return new Conversation(row.id(), peer, title, row.createdAt(),
        updated.isBefore(row.createdAt()) ? row.createdAt() : updated, metadata.activeGrant(),metadata.avatarRef());
  }

  private static TextMessage text(Message message) {
    return new TextMessage(message.id(), message.clientMessageId(), message.conversationId(),
        message.senderId(), message.serverSequence(), message.createdAt(), message.text(),message.attachments());
  }
}
