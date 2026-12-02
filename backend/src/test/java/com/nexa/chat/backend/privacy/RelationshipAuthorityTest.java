package com.nexa.chat.backend.privacy;

import static com.nexa.chat.backend.privacy.RelationshipAuthority.Lifecycle.*;
import static com.nexa.chat.backend.privacy.RelationshipAuthority.Purpose.*;
import static com.nexa.chat.backend.privacy.RelationshipAuthority.Verdict.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.privacy.FencedRelationshipAuthority.Facts;
import com.nexa.chat.backend.privacy.RelationshipAuthority.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RelationshipAuthorityTest {
  private final AccountPair pair = new AccountPair(new UUID(0, 1), new UUID(0, 2));
  private final GrantKey grant = new GrantKey(UUID.randomUUID(), 1);
  private final Query open = new Query(pair, OPEN, null, null);
  private final Query send = new Query(pair, SEND_NEW, grant, null);
  private final RelationshipPrivacy.CurrentPair eligible = currentPair(true, true, false, false);

  @Test
  void firstAndRepeatedOpenRequireCurrentAclButNoExistingGrant() {
    assertEquals(ALLOWED, decide(open, eligible, true, false, null, true, true));
    assertEquals(ALLOWED, decide(open, eligible, false, true, ACTIVE, true, true));
    assertEquals(DENIED, decide(open, eligible, false, false, ACTIVE, true, true));
    assertEquals(DENIED, decide(open, eligible, true, false, ACTIVE, false, true));
    assertEquals(DENIED, decide(open, eligible, true, false, ACTIVE, true, false));
    assertEquals(DENIED, decide(open, currentPair(false, true, false, false),
        true, false, null, true, true));
    assertEquals(DENIED, decide(open, currentPair(true, false, false, false),
        true, false, null, true, true));
  }

  @Test
  void unblockCanRestoreOpenEligibilityButRetiredGrantCannotSend() {
    assertEquals(DENIED, decide(open, currentPair(true, true, true, false),
        true, true, RETIRED, true, true));
    assertEquals(DENIED, decide(open, currentPair(true, true, false, true),
        true, true, RETIRED, true, true));
    assertEquals(ALLOWED, decide(open, eligible, true, true, RETIRED, true, true));
    assertEquals(DENIED, decide(send, eligible, true, true, RETIRED, true, true));
    assertEquals(DENIED, decide(send, eligible, true, true, null, true, true));
    assertEquals(ALLOWED, decide(send, eligible, true, true, ACTIVE, true, true));
    var staleGeneration = new Query(pair, SEND_NEW, new GrantKey(grant.id(), 0), null);
    assertEquals(DENIED, decide(staleGeneration, eligible, true, true, ACTIVE, true, true));
  }

  private Verdict decide(Query query, RelationshipPrivacy.CurrentPair accounts, boolean friendship,
      boolean consent, Lifecycle lifecycle, boolean openPermit, boolean metadata) {
    return FencedRelationshipAuthority.evaluate(query,
        new Facts(accounts, false, friendship, consent, lifecycle == null ? null : grant,
            lifecycle, openPermit, metadata, false, false, false, false, 1)).verdict();
  }

  private static RelationshipPrivacy.CurrentPair currentPair(
      boolean actor, boolean peer, boolean actorBlocks, boolean peerBlocks) {
    return new RelationshipPrivacy.CurrentPair(actor, peer, actorBlocks, peerBlocks);
  }
}
