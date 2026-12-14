package com.nexa.chat.feature.profile;

import com.google.gson.JsonObject;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession.SelfProfile;
import java.util.UUID;

// Main-thread, scoped to a single verified login. A null edit is a refresh GET.
interface ProfileMutation {
    enum Result { OK, CONFLICT, INVALID, UNAVAILABLE }
    interface Completion { void finish(Result status, SelfProfile profile); }
    boolean current(UUID id);
    Runnable submit(JsonObject edit, Completion completion);

    static String stripName(String raw) {
        int start = 0, end = raw.length();
        while (start < end && Character.isWhitespace(raw.charAt(start))) start++;
        while (end > start && Character.isWhitespace(raw.charAt(end - 1))) end--;
        return raw.substring(start, end);
    }

    static boolean valid(String text, boolean name) {
        return (!name || !text.isEmpty())
                && text.codePointCount(0, text.length()) <= (name ? 80 : 500)
                && text.codePoints().noneMatch(c -> c == 0 || Character.getType(c) == Character.SURROGATE
                        || name && Character.isISOControl(c));
    }

    static JsonObject changes(SelfProfile base, String name, String bio) {
        JsonObject edit = new JsonObject();
        edit.addProperty("expectedVersion", base.version);
        if (!name.equals(base.displayName == null ? "" : base.displayName))
            edit.addProperty("displayName", stripName(name));
        if (!bio.equals(base.bio == null ? "" : base.bio))
            edit.addProperty("bio", bio.isEmpty() ? null : bio);
        return edit;
    }
}
