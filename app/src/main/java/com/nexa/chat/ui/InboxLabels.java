package com.nexa.chat.ui;

/** Formatting only. Null means the owner has supplied no authorized value. */
final class InboxLabels {
    private InboxLabels() {}

    static String badge(Integer count) {
        if (count == null || count <= 0) return "";
        return count > 99 ? "99+" : count.toString();
    }

    static String preview(String body, boolean mine, String ownPrefix, String sender) {
        if (body == null || body.trim().isEmpty()) return "";
        String prefix = mine ? ownPrefix : sender;
        if (!mine && prefix != null) {
            prefix = prefix.trim();
            if (prefix.matches("(?i)[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")
                    || prefix.matches("(?s).*([\\p{Cc}\\p{Zl}\\p{Zp}]).*")) prefix = null;
        }
        String line = body.replaceAll("[\\r\\n\\t]+", " ").trim();
        return prefix == null || prefix.trim().isEmpty() ? line : prefix + ": " + line;
    }
}
