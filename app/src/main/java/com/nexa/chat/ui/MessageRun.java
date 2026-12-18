package com.nexa.chat.ui;

import java.time.Instant;
import java.time.ZoneId;

public final class MessageRun {
    private MessageRun() {}
    public static boolean adjacent(Object sender, Instant at, Object next, Instant then) {
        if (sender == null || !sender.equals(next) || at == null || then == null
                || then.isBefore(at) || java.time.Duration.between(at,then).compareTo(java.time.Duration.ofMinutes(3)) > 0)
            return false;
        try {
            ZoneId zone = ZoneId.systemDefault();
            return at.atZone(zone).toLocalDate().equals(then.atZone(zone).toLocalDate());
        } catch (java.time.DateTimeException invalid) { return false; }
    }
}
