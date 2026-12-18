package com.nexa.chat.ui;

import org.junit.Test;
import static org.junit.Assert.*;

public class InboxLabelsTest {
    @Test public void absentPreviewNeverShowsSender() {
        assertEquals("", InboxLabels.preview(null, false, "You", "hidden"));
        assertEquals("", InboxLabels.preview("  ", true, "You", null));
    }
    @Test public void countNeedsPositiveEvidence() {
        assertEquals("", InboxLabels.badge(null));
        assertEquals("", InboxLabels.badge(-1));
        assertEquals("", InboxLabels.badge(0));
        assertEquals("99", InboxLabels.badge(99));
        assertEquals("99+", InboxLabels.badge(100));
    }
    @Test public void onlyConfirmedOwnGetsPrefix() {
        assertEquals("Bạn: Hẹn nhé 🌿", InboxLabels.preview("Hẹn\nnhé 🌿", true, "Bạn", "hidden"));
        assertEquals("Mai: Hi", InboxLabels.preview("Hi", false, "You", "Mai"));
        assertEquals("Hello", InboxLabels.preview("Hello", false, "You", null));
    }
}
