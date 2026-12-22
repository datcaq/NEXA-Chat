package com.nexa.chat.backend.messaging;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ServingSignalTest {
  @Test void peerRefreshAtEqualReadRevisionAndDuplicateSuppression() {
    var before = new Reactions.Witness(3, 1, 7);
    assertTrue(new Reactions.Witness(3, 2, 7).changedFrom(before));
    assertTrue(new Reactions.Witness(4, 1, 7).changedFrom(before));
    assertFalse(new Reactions.Witness(3, 1, 8).changedFrom(before));
    assertFalse(before.changedFrom(before));
  }

  @Test void profileRefreshInvalidatesWithoutSendingPreviousTitle() {
    var before = new Reactions.Witness(1, 1, 1, "Original");
    assertTrue(new Reactions.Witness(1, 1, 1, "Updated").changedFrom(before));
    assertTrue(new Reactions.Witness(1, 1, 1, null).changedFrom(before));
    assertFalse(before.changedFrom(before));
    assertFalse(before.toString().contains("Original"));
  }

  @Test void invitationChangeInvalidatesEvenAtSameReadRevision() {
    UUID first = UUID.randomUUID();
    var empty = new Reactions.Witness(1,1,1,"Room");
    var ringing = new Reactions.Witness(1,1,1,"Room",first,1);
    assertTrue(ringing.changedFrom(empty));
    assertFalse(ringing.changedFrom(ringing));
    assertTrue(new Reactions.Witness(1,1,1,"Room",first,2).changedFrom(ringing));
    assertTrue(new Reactions.Witness(1,1,1,"Room",UUID.randomUUID(),1).changedFrom(ringing));
    assertTrue(empty.changedFrom(ringing));
    assertFalse(ringing.toString().contains(first.toString()));
  }

  @Test void denialTraceNeverRendersClientContentOrSession() {
    var send = new DirectMessagingService.Send(UUID.randomUUID(), UUID.randomUUID(),
        UUID.randomUUID(), "private", List.of(UUID.randomUUID()));
    var trace = new MediaSettlement.Trace(UUID.randomUUID(), send, 1, UUID.randomUUID());
    assertEquals("MediaSettlement.Trace[redacted]", trace.toString());
  }

  @Test void canonicalTypesMatchAcrossTransportsAndRejectUnknownValues() {
    for(String kind:List.of("MEDIA","IMAGE","FILE","VIDEO","AUDIO"))
      assertEquals("MEDIA",ServingTimeline.canonicalKind(kind));
    for(String kind:List.of("VOICE","LOCATION","TEXT"))
      assertEquals(kind,ServingTimeline.canonicalKind(kind));
    assertThrows(DirectRestErrors.Failure.class,()->ServingTimeline.canonicalKind("UNKNOWN"));
  }
}
