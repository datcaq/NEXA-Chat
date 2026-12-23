package com.nexa.chat.backend.groups;

import java.util.UUID;
import java.util.function.Consumer;
import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;

public final class CandidateGroupSend {
  public static GroupCandidateOperations.SendResult apply(GroupCandidateOperations service, VerifiedCaller caller,
      UUID conversation, UUID period, UUID key, String body, Consumer<GroupCandidateOperations.SendResult> attach) {
    return service.sendAtomic(caller,conversation,period,key,body, membership -> {},attach);
  }
}
