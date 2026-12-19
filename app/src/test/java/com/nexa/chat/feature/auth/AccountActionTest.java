package com.nexa.chat.feature.auth;

import static com.nexa.chat.feature.auth.AccountAction.*;
import static org.junit.Assert.*;
import org.junit.Test;

public class AccountActionTest {
    @Test public void onlyVerificationCanOfferResendAndTimeComesFromOwner() {
        var page = new Page(Step.VERIFY, AccountAction.Error.RATE_LIMIT, 5_001, true);
        assertTrue(page.resend);
        assertEquals(2, page.seconds(4_000));
        assertEquals(1, page.seconds(5_000));
        assertEquals(0, page.seconds(5_001));
        assertEquals(0, page.seconds(8_000));
        for (Step step : Step.values()) if (step != Step.VERIFY)
            assertFalse(new Page(step, AccountAction.Error.NONE, 1000, true).resend);
    }
    @Test public void stepsCannotBeReusedForAnotherAccountOperation() {
        assertFalse(allowed(Operation.DELETE, Step.IDENTIFIER));
        assertFalse(allowed(Operation.DELETE, Step.RESET));
        assertFalse(allowed(Operation.PHONE, Step.RESET));
        assertFalse(allowed(Operation.RECOVER, Step.REAUTHENTICATE));
        assertTrue(allowed(Operation.PHONE, Step.CONFIRM));
        assertTrue(allowed(Operation.RECOVER, Step.RESET));
        assertTrue(allowed(Operation.DELETE, Step.CONFIRM));
    }
}
