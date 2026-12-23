package com.nexa.chat.feature.messaging.inbox;

import java.math.BigDecimal;

/** Canonical numeric coordinates only. Never forward a URL from a message. */
final class MapTarget {
    final String point;
    final String web;

    private static String decimal(double value) {
        return value == Math.rint(value) ? Double.toString(value)
                : BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    static boolean fresh(long now, long measured, boolean mock) {
        return !mock && measured > 0 && measured <= now && now - measured <= 60_000_000_000L;
    }

    MapTarget(double lat, double lon) {
        if (!Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat)>90 || Math.abs(lon)>180)
            throw new IllegalArgumentException("Invalid coordinates");
        point = decimal(lat) + "," + decimal(lon);
        web = "https://www.google.com/maps/search/?api=1&query=" + point.replace(",", "%2C");
    }
}
