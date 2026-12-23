package com.nexa.chat.feature.home;

import com.google.zxing.qrcode.decoder.Decoder;
import org.junit.Test;
import static org.junit.Assert.*;

public class IdentityQrTest {
    @Test public void validOpaqueRoundTripAndBufferClearing() throws Exception {
        String original = "nexa.identity.v1." + "a".repeat(43);
        char[] raw = original.toCharArray();
        var matrix = IdentityQr.render(raw, 2, 1);
        assertArrayEquals(new char[raw.length],raw);
        int[] rect = matrix.getEnclosingRectangle();
        int module = 0;
        while (matrix.get(rect[0]+module,rect[1])) module++;
        module /= 7;
        int size = rect[2]/module;
        boolean[][] bits = new boolean[size][size];
        for (int y=0;y<size;y++) for(int x=0;x<size;x++)
            bits[y][x] = matrix.get(rect[0]+x*module,rect[1]+y*module);
        assertEquals(original,new Decoder().decode(bits).getText());
    }
    @Test public void rejectsExpiredMalformedOrPrivatePayload() {
        String valid = "nexa.identity.v1." + "b".repeat(43);
        assertThrows(IllegalArgumentException.class,()->IdentityQr.render(valid.toCharArray(),9,9));
        for (String value : new String[]{"+12025550123","https://example.invalid",valid+"x",valid.replace('b','!')}) {
            char[] raw = value.toCharArray();
            assertThrows(IllegalArgumentException.class,()->IdentityQr.render(raw,2,1));
            assertArrayEquals(new char[raw.length],raw);
        }
    }
}
