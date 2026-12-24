package com.nexa.chat.backend.messaging;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class LeaseWindowTest {
  @Test void earlyOrStaleClockHintsCannotRequestDelay(){
    assertFalse(DirectCallWire.renewalWindow(-1));
    assertFalse(DirectCallWire.renewalWindow(4_999_999_999L));
    assertTrue(DirectCallWire.renewalWindow(5_000_000_000L));
    assertTrue(DirectCallWire.renewalWindow(89_999_999_999L));
    assertFalse(DirectCallWire.renewalWindow(90_000_000_000L));
  }
}
