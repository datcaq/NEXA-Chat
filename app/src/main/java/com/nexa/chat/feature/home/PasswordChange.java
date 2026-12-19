package com.nexa.chat.feature.home;

/** Presentation validation only. The scoped TV2 adapter owns the exchange and all proof material. */
final class PasswordChange {
    enum Problem { REQUIRED, LENGTH, SAME, MISMATCH }

    static Problem validate(CharSequence text) {
        int bytes = 0;
        boolean blank = true;
        for (int i = 0; i < text.length();) {
            int cp = Character.codePointAt(text, i);
            if (cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE) return Problem.LENGTH;
            if (!Character.isWhitespace(cp)) blank = false;
            bytes += cp < 128 ? 1 : cp < 2048 ? 2 : cp < 65536 ? 3 : 4;
            if (bytes > 72) return Problem.LENGTH;
            i += Character.charCount(cp);
        }
        return blank ? Problem.REQUIRED : null;
    }

    static Problem[] errors(CharSequence current, CharSequence next, CharSequence confirm) {
        Problem[] errors = { validate(current), validate(next), validate(confirm) };
        if (errors[1] == null && same(current, next)) errors[1] = Problem.SAME;
        if (errors[2] == null && !same(next, confirm)) errors[2] = Problem.MISMATCH;
        return errors;
    }

    private static boolean same(CharSequence left, CharSequence right) {
        if (left.length() != right.length()) return false;
        for (int i = 0; i < left.length(); i++)
            if (left.charAt(i) != right.charAt(i)) return false;
        return true;
    }

    private PasswordChange() {}
}
