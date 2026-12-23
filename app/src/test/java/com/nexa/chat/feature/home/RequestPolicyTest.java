package com.nexa.chat.feature.home;

import static com.nexa.chat.feature.home.RequestPolicy.State.*;
import static org.junit.Assert.*;

import com.nexa.chat.feature.messaging.v4.MessagingContract.Status;
import java.time.Duration;
import java.time.Instant;
import org.junit.Test;

public class RequestPolicyTest {
    private static final Instant SENT = Instant.parse("2026-01-31T23:59:00Z");

    @Test public void thirtyDayExpiryDoesNotDependOnCalendarMonthOrLocalTimezone() {
        Instant end = SENT.plus(Duration.ofDays(30));
        assertEquals(PENDING, RequestPolicy.state(Status.PENDING, SENT, end.minusMillis(1)));
        assertEquals(EXPIRED, RequestPolicy.state(Status.PENDING, SENT, end));
        assertEquals(EXPIRED, RequestPolicy.state(Status.PENDING, SENT, end.plusMillis(1)));
    }

    @Test public void terminalDecisionsAreNeverReinterpretedAsExpiryOrAuthority() {
        Instant later = SENT.plus(Duration.ofDays(60));
        assertEquals(ACCEPTED, RequestPolicy.state(Status.ACCEPTED, SENT, later));
        assertEquals(DECLINED, RequestPolicy.state(Status.REJECTED, SENT, later));
    }

    @Test public void cooldownStartsAtDeclineAndNeverOverridesPrivacyOrAPendingPair() {
        Instant end = SENT.plus(Duration.ofDays(7));
        assertFalse(RequestPolicy.mayIntroduce(true, false, SENT, end.minusMillis(1)));
        assertTrue(RequestPolicy.mayIntroduce(true, false, SENT, end));
        assertFalse(RequestPolicy.mayIntroduce(false, false, SENT, end));
        assertFalse(RequestPolicy.mayIntroduce(true, true, SENT, end));
        assertFalse(RequestPolicy.mayIntroduce(false, false, null, end));
        assertTrue(RequestPolicy.mayIntroduce(true, false, null, end));
    }

    @Test public void plainTextMustContainVisibleContent() {
        assertFalse(RequestPolicy.hasText(""));
        assertFalse(RequestPolicy.hasText(" \t\u00a0\u3000\n"));
        assertTrue(RequestPolicy.hasText("Xin chào"));
        assertTrue(RequestPolicy.hasText("你好"));
    }

    @Test public void resendRequiresSenderPermissionAndNeverGuessesMissingDeclineTime() {
        Instant now = SENT.plus(Duration.ofDays(7));
        assertFalse(RequestPolicy.mayResend(DECLINED, true, false, null, now));
        assertFalse(RequestPolicy.mayResend(DECLINED, true, false, SENT, now.minusNanos(1)));
        assertTrue(RequestPolicy.mayResend(DECLINED, true, false, SENT, now));
        assertFalse(RequestPolicy.mayResend(DECLINED, true, true, SENT, now));
        assertFalse(RequestPolicy.mayResend(DECLINED, false, false, SENT, now));
        assertFalse(RequestPolicy.mayResend(PENDING, true, false, SENT, now));
        assertFalse(RequestPolicy.mayResend(ACCEPTED, true, false, SENT, now));
        assertFalse(RequestPolicy.mayResend(EXPIRED, false, false, null, now));
        assertTrue(RequestPolicy.mayResend(EXPIRED, true, false, null, now));
    }
}
