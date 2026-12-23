package com.nexa.chat.backend.groups;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class GroupClosureTest {
  @Test void periodRequiredAndBound() {
    var period=UUID.randomUUID();
    GroupClosureController.requirePeriod(period,period);
    assertEquals(404,assertThrows(GroupProblem.class,()->GroupClosureController.requirePeriod(null,period)).status);
    assertThrows(GroupProblem.class,()->GroupClosureController.requirePeriod(UUID.randomUUID(),period));
  }
}
