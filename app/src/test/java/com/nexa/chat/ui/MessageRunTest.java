package com.nexa.chat.ui;

import org.junit.Test;
import java.time.*;
import static org.junit.Assert.*;

public class MessageRunTest {
    private final Instant noon = LocalDate.now().atTime(12,0).atZone(ZoneId.systemDefault()).toInstant();
    @Test public void groupsOnlySameSenderWithinWindow() {
        assertTrue(MessageRun.adjacent("a",noon,"a",noon.plusSeconds(180)));
        assertFalse(MessageRun.adjacent("a",noon,"a",noon.plusSeconds(181)));
        assertFalse(MessageRun.adjacent("a",noon,"b",noon));
        assertFalse(MessageRun.adjacent(null,noon,null,noon));
    }
    @Test public void neverJoinsAcrossMidnightOrReverseTime() {
        Instant day=LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant();
        assertFalse(MessageRun.adjacent("a",day.minusSeconds(1),"a",day));
        assertFalse(MessageRun.adjacent("a",noon,"a",noon.minusSeconds(1)));
        assertFalse(MessageRun.adjacent("a",null,"a",noon));
    }
}
