package com.nexa.chat.backend.privacy;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import java.util.Objects;
import java.util.UUID;

/** Current decisions for a verified caller, evaluated in the caller's pair-fenced transaction. */
public interface RelationshipAuthority {
  Decision decide(VerifiedCaller caller, Query query);

  enum Verdict { ALLOWED, DENIED, UNAVAILABLE }

  enum Purpose {
    DISCOVER,
    /** Current pre-issuance ACL. Issuing or reusing a grant belongs to the server C5 operation. */
    OPEN,
    SEND_NEW, METADATA, HISTORY, REQUESTED_SCOPE, ORIGINAL_OPERATION, RETIRED_REPLAY
  }

  enum Lifecycle { ACTIVE, RETIRED }

  record GrantKey(UUID id, long generation) {
    public GrantKey {
      Objects.requireNonNull(id);
      if (generation < 0) throw new IllegalArgumentException("Negative grant generation");
    }
  }

  record Query(AccountPair pair, Purpose purpose, GrantKey grant, UUID committedOperationId) {
    public Query {
      Objects.requireNonNull(pair);
      Objects.requireNonNull(purpose);
      if ((purpose == Purpose.SEND_NEW || purpose == Purpose.ORIGINAL_OPERATION || purpose == Purpose.RETIRED_REPLAY) && grant == null) {
        throw new IllegalArgumentException("Missing grant identity");
      }
      if ((purpose == Purpose.ORIGINAL_OPERATION || purpose == Purpose.RETIRED_REPLAY)
          && committedOperationId == null) {
        throw new IllegalArgumentException("Missing committed operation identity");
      }
    }
  }

  /** Policy revision is internal and is absent if no facts could be read. */
  record Decision(Verdict verdict, Long policyRevision) {}
}
