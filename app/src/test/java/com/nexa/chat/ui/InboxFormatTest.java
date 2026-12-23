package com.nexa.chat.ui;

import com.nexa.chat.feature.messaging.model.Conversation;
import com.nexa.chat.feature.messaging.model.ConversationType;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Locale;
import org.junit.Test;
import static org.junit.Assert.*;

public class InboxFormatTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-17T18:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));
    private String stamp(String value) {
        return InboxFormat.timestamp(value, CLOCK, Locale.ENGLISH, "Yesterday");
    }

    @Test public void zonedLabels() {
        assertEquals("00:30", stamp("2026-12-17T17:30:00Z"));
        assertEquals("Yesterday", stamp("2026-12-17T16:59:59Z"));
        assertEquals("Tue", stamp("2026-12-15T00:00:00Z"));
        assertEquals("01/02", stamp("2026-02-01T00:00:00Z"));
        assertEquals("30/12/2025", stamp("2025-12-30T00:00:00Z"));
    }
    @Test public void invalidNeverFallsBackToDeviceTime() {
        assertEquals("", stamp(null));
        assertEquals("", stamp("pending"));
    }
    @Test public void searchFoldsVietnamese() {
        assertEquals("quoc dat", InboxFormat.key("  Quốc Đạt "));
    }
    @Test public void stableNewestFirstAndInvalidLast() {
        var a = new Conversation("a", ConversationType.DIRECT, "a", null, null, "2026-12-17T12:00:00Z");
        var b = new Conversation("b", ConversationType.DIRECT, "b", null, null, "2026-12-18T12:00:00Z");
        var c = new Conversation("c", ConversationType.DIRECT, "c", null, null, "2026-12-17T12:00:00Z");
        var bad = new Conversation("d", ConversationType.DIRECT);
        var rows = Arrays.asList(bad, a, b, c);
        assertEquals(Arrays.asList(b, a, c, bad), InboxFormat.sorted(rows));
        assertSame(bad, rows.get(0));
    }
}
