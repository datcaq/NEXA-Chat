package com.nexa.chat.backend.privacy;

import static org.junit.jupiter.api.Assertions.*;

import com.nexa.chat.backend.privacy.RelationshipPrivacy.CurrentPair;
import org.junit.jupiter.api.Test;

class RelationshipPrivacyTest {
  private final CurrentPair eligible = new CurrentPair(true, true, false, false);

  @Test void discoveryRequiresOptInAndAnEligiblePair() {
    assertTrue(RelationshipPrivacy.mayDiscover(eligible, true));
    assertFalse(RelationshipPrivacy.mayDiscover(eligible, false));
    assertFalse(RelationshipPrivacy.mayDiscover(null, true));
    assertFalse(RelationshipPrivacy.mayDiscover(new CurrentPair(true, false, false, false), true));
  }

  @Test void directRequiresCurrentGrantEvenWhenNeitherSideBlocks() {
    assertTrue(RelationshipPrivacy.mayInteractDirect(eligible, true));
    assertFalse(RelationshipPrivacy.mayInteractDirect(eligible, false));
    assertFalse(RelationshipPrivacy.mayInteractDirect(null, true));
  }

  @Test void eitherBlockDirectionDeniesDiscoveryAndDirect() {
    for (CurrentPair pair : new CurrentPair[] {new CurrentPair(true, true, true, false),
        new CurrentPair(true, true, false, true)}) {
      assertFalse(RelationshipPrivacy.mayDiscover(pair, true));
      assertFalse(RelationshipPrivacy.mayInteractDirect(pair, true));
    }
  }

  @Test void unavailableOrIneligibleActorsCannotInteract() {
    assertFalse(RelationshipPrivacy.mayInteractDirect(new CurrentPair(false, true, false, false), true));
    assertFalse(RelationshipPrivacy.mayInteractDirect(new CurrentPair(true, false, false, false), true));
  }
}
