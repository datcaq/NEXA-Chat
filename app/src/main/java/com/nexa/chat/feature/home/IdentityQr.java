package com.nexa.chat.feature.home;

import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import java.util.Arrays;

/** Only accept the server-issued, opaque Package 2 identity format. */
final class IdentityQr {
    static BitMatrix render(char[] code, long expiresAt, long now) throws WriterException {
        if (code == null) throw new IllegalArgumentException();
        try {
            if (expiresAt <= now || code.length != 60) throw new IllegalArgumentException();
            String value = new String(code);
            if (!value.matches("nexa[.]identity[.]v1[.][A-Za-z0-9_-]{43}"))
                throw new IllegalArgumentException();
            return new QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 512, 512);
        } finally {
            Arrays.fill(code, (char) 0);
        }
    }
}
