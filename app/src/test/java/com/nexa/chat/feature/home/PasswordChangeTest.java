package com.nexa.chat.feature.home;

import static com.nexa.chat.feature.home.PasswordChange.Problem.*;
import static org.junit.Assert.*;

import com.nexa.chat.feature.home.PasswordChange.Problem;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.Test;

public class PasswordChangeTest {
    @Test public void utf8LimitCountsBytesRatherThanUtf16Units() {
        for (String value : List.of("x".repeat(72), "é".repeat(36), "界".repeat(24),
                "🙂".repeat(18), "界".repeat(22) + "é🙂")) {
            assertEquals(72, value.getBytes(StandardCharsets.UTF_8).length);
            assertNull(PasswordChange.validate(value));
            assertEquals(LENGTH, PasswordChange.validate(value + "x"));
        }
        assertEquals(LENGTH, PasswordChange.validate("a".repeat(71) + "é"));
        assertEquals(LENGTH, PasswordChange.validate("a".repeat(70) + "界"));
        assertEquals(LENGTH, PasswordChange.validate("a".repeat(69) + "🙂"));
    }

    @Test public void blankOrIllFormedInputDoesNotBecomeAValidPassword() {
        for (String blank : List.of("", " ", "\t\n", "\u2003\u3000")) {
            assertEquals(REQUIRED, PasswordChange.validate(blank));
        }
        for (String bad : List.of("\ud800", "\udc00", "a\ud800x", "a\udc00x", "\udc00\ud800")) {
            assertEquals(LENGTH, PasswordChange.validate(bad));
        }
        assertNull(PasswordChange.validate(" x "));
    }

    @Test public void requiredAndByteLimitErrorsAreKeptOnTheCorrectField() {
        assertArrayEquals(new Problem[]{REQUIRED, REQUIRED, REQUIRED},
                PasswordChange.errors("", " ", "\t"));
        String tooLong = "🙂".repeat(19);
        assertArrayEquals(new Problem[]{LENGTH, null, null},
                PasswordChange.errors(tooLong, "new", "new"));
        assertArrayEquals(new Problem[]{null, LENGTH, LENGTH},
                PasswordChange.errors("old", tooLong, tooLong));
        assertArrayEquals(new Problem[]{null, null, REQUIRED},
                PasswordChange.errors("old", "new", ""));
        assertArrayEquals(new Problem[]{null, null, LENGTH},
                PasswordChange.errors("old", "new", tooLong));
    }

    @Test public void sameAndConfirmationAreComparedByExactContentAcrossCharSequences() {
        assertArrayEquals(new Problem[]{null, SAME, null},
                PasswordChange.errors(new StringBuilder("old"), CharBuffer.wrap("old"), "old"));
        assertArrayEquals(new Problem[]{null, SAME, MISMATCH},
                PasswordChange.errors("old", "old", "different"));
        assertArrayEquals(new Problem[]{null, null, MISMATCH},
                PasswordChange.errors("old", "new", "NEW"));
        assertArrayEquals(new Problem[]{null, null, MISMATCH},
                PasswordChange.errors("old", "é", "e\u0301"));
        assertArrayEquals(new Problem[]{null, null, null},
                PasswordChange.errors("old", "old ", new StringBuilder("old ")));
    }
}
