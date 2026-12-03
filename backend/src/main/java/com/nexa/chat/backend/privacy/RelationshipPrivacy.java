package com.nexa.chat.backend.privacy;

/** Read-side privacy rules evaluated against a current, authoritative snapshot. */
public final class RelationshipPrivacy {
  private RelationshipPrivacy() {}

  /**
   * The lookup caller maps every denial to the same concealed result.
   * A missing snapshot is denied, including an absent or undiscoverable target.
   */
  public static boolean mayDiscover(CurrentPair pair, boolean targetOptedIn) {
    return targetOptedIn && eligibleUnblockedPair(pair);
  }

  /**
   * The caller supplies the current grant for opening or sending. Its derivation and
   * historical binding classification belong to the relationship authority. History and replay have separate disclosure rules.
   */
  public static boolean mayInteractDirect(CurrentPair pair, boolean currentGrant) {
    return currentGrant && eligibleUnblockedPair(pair);
  }

  private static boolean eligibleUnblockedPair(CurrentPair pair) {
    return pair != null && pair.actorEligible() && pair.peerEligible()
        && !pair.actorBlocksPeer() && !pair.peerBlocksActor();
  }

  public record CurrentPair(boolean actorEligible, boolean peerEligible,
      boolean actorBlocksPeer, boolean peerBlocksActor) {}
}
