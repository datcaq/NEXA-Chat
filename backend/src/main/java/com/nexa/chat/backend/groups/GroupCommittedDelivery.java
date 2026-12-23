package com.nexa.chat.backend.groups;

/** Publishes newly committed GROUP sends to the enabled realtime transport. */
public interface GroupCommittedDelivery {
  void publishCommittedGroupSend(GroupCandidateOperations.SendResult committed);
}
