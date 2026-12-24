package com.nexa.chat.backend.groups;

import java.util.Collection;
import java.util.UUID;

/**
 * TV1 integration: must check existence, discoverability and both block directions. Run inside the
 * caller transaction; never authorize from Android-provided eligibility.
 */
public interface GroupDirectory {
  void requireExistingUser(UUID user);

  default void requireExistingUser(UUID user, UUID session) {
    requireExistingUser(user);
  }

  void requireEligibleInvitation(UUID inviter, UUID invitee);

  default void prepareInvitations(UUID actor, UUID session, UUID inviter, Collection<UUID> invitees) {}

  default void requireEligibleInvitation(UUID actor, UUID session, UUID inviter, UUID invitee) {
    requireEligibleInvitation(inviter, invitee);
  }
}
