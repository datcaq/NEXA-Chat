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

  @Test void denialTraceNeverRendersClientContentOrSession() {
    var send = new DirectMessagingService.Send(UUID.randomUUID(), UUID.randomUUID(),
        UUID.randomUUID(), "private", List.of(UUID.randomUUID()));
    var trace = new MediaSettlement.Trace(UUID.randomUUID(), send, 1, UUID.randomUUID());
    assertEquals("MediaSettlement.Trace[redacted]", trace.toString());
  }
}
