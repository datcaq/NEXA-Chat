package com.nexa.chat.ui;

import com.nexa.chat.feature.messaging.model.Conversation;
import java.text.Normalizer;
import java.time.*;
import java.time.format.*;
import java.util.*;

public final class InboxFormat {
    private InboxFormat() {}

    private static Instant instant(String raw) {
        if (raw == null) return null;
        try { return Instant.parse(raw); }
        catch (DateTimeException invalid) { return null; }
    }

    /** Stable for equal or absent timestamps. Never reorder the message timeline. */
    public static List<Conversation> sorted(List<Conversation> rows) {
        var times = new IdentityHashMap<Conversation, Instant>();
        for (Conversation row : rows) times.put(row, instant(row.getUpdatedAt()));
        var ordered = new ArrayList<>(rows);
        ordered.sort(Comparator.comparing(times::get, Comparator.nullsLast(Comparator.reverseOrder())));
        return ordered;
    }

    public static String key(String value) {
        return Normalizer.normalize(value.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd');
    }

    public static String timestamp(String raw, Clock clock, Locale locale, String yesterday) {
        Instant value = instant(raw);
        if (value == null) return "";
        try {
            var date = value.atZone(clock.getZone());
            var today = LocalDate.now(clock);
            var day = date.toLocalDate();
            if (day.equals(today)) return date.format(DateTimeFormatter.ofPattern("HH:mm", locale));
            if (day.equals(today.minusDays(1))) return yesterday;
            if (day.isBefore(today) && day.isAfter(today.minusDays(7)))
                return day.getDayOfWeek().getDisplayName(TextStyle.SHORT, locale);
            return day.format(DateTimeFormatter.ofPattern(
                    day.getYear() == today.getYear() ? "dd/MM" : "dd/MM/yyyy", locale));
        } catch (DateTimeException outOfRange) { return ""; }
    }
}
