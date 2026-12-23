package com.nexa.chat.ui;

import java.util.UUID;
import com.google.i18n.phonenumbers.PhoneNumberUtil;

public final class QuickData {
    private QuickData() {}

    public static String phone(String raw) {
        if (raw == null || raw.length() > 20) return null;
        String value = raw.startsWith("tel:") ? raw.substring(4) : raw;
        if (!value.matches("[+][1-9][0-9]{6,14}")) return null;
        var util = PhoneNumberUtil.getInstance();
        try {
            var number = util.parse(value, "ZZ");
            return util.isValidNumber(number) &&
                    value.equals(util.format(number, PhoneNumberUtil.PhoneNumberFormat.E164)) ? value : null;
        } catch (com.google.i18n.phonenumbers.NumberParseException invalid) {
            return null;
        }
    }

    public static boolean include(boolean all, boolean onlyWork, boolean marked) {
        return !all || onlyWork == marked;
    }

    static String workKey(UUID account, UUID conversation, UUID authority) {
        return UUID.nameUUIDFromBytes((account.toString() + ":" + conversation + ":" + authority.toString())
                .getBytes(java.nio.charset.StandardCharsets.US_ASCII)).toString();
    }
}
