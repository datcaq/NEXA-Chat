package com.nexa.chat.feature.messaging.realtime;

import java.nio.charset.StandardCharsets;
import org.junit.Test;
import static org.junit.Assert.*;

public class ScopedMediaDataTest {
    @Test public void randomAccessIsBoundedAndCloseErasesOriginalDownload() {
        byte[] data = "%PDF-1.7".getBytes(StandardCharsets.US_ASCII);
        var media = ScopedMediaData.take("application/pdf", data);
        assertNotNull(media);
        assertEquals("NEXA.pdf", media.displayName);
        byte[] part = new byte[5];
        assertEquals(3, media.read(5, part, 1, 4));
        assertArrayEquals(new byte[]{0, '1', '.', '7', 0}, part);
        assertEquals(1, media.read(0, part, 0, 1));
        assertEquals('%', part[0]);
        assertEquals(-1, media.read(-1, part, 0, 1));
        assertEquals(-1, media.read(Long.MAX_VALUE, part, 0, 1));
        media.close();
        media.close();
        assertArrayEquals(new byte[data.length], data);
        assertEquals(0, media.size());
        assertEquals(-1, media.read(0, part, 0, 1));
    }

    @Test public void unknownMismatchedAndTruncatedFormatsAreRejectedAndErased() {
        for (String mime : new String[]{null, "text/html", "image/gif", "video/mp4", "image/png", "image/jpeg"}) {
            byte[] bytes = "%PDF-1.7".getBytes(StandardCharsets.US_ASCII);
            assertNull(ScopedMediaData.take(mime, bytes));
            assertArrayEquals(new byte[bytes.length], bytes);
        }
        assertNull(ScopedMediaData.take("application/pdf", null));
        assertNull(ScopedMediaData.take("video/mp4", new byte[]{0, 0, 0, 8, 'f', 't'}));
    }

    @Test public void supportedMediaSignaturesUseGenericSafeNames() {
        assertEquals("NEXA.mp4", ScopedMediaData.take("video/mp4",
                new byte[]{0, 0, 0, 8, 'f', 't', 'y', 'p'}).displayName);
        assertEquals("NEXA.png", ScopedMediaData.take("image/png",
                new byte[]{(byte)137, 80, 78, 71, 13, 10, 26, 10}).displayName);
        assertEquals("NEXA.jpg", ScopedMediaData.take("image/jpeg",
                new byte[]{(byte)255, (byte)216, (byte)255}).displayName);
    }

    @Test public void oversizedImageIsWipedEvenWithMatchingSignature() {
        byte[] data = new byte[8 * 1024 * 1024 + 1];
        data[0] = (byte)255;
        data[1] = (byte)216;
        data[2] = (byte)255;
        data[data.length - 1] = 1;
        assertNull(ScopedMediaData.take("image/jpeg", data));
        assertEquals(0, data[0]);
        assertEquals(0, data[data.length - 1]);
    }
}
