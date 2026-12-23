package com.nexa.chat.feature.messaging.media;

import java.io.IOException;
import org.junit.Test;
import static org.junit.Assert.*;

public class DocumentKindTest {
    private LocalAttachment file(String mime, long bytes) throws IOException {
        return new LocalAttachment(LocalAttachment.Kind.FILE, "untrusted.pdf", bytes, mime).forUpload();
    }
    @Test public void downloadsPickerUsesMimeNotExtension() throws Exception {
        assertEquals(LocalAttachment.Kind.IMAGE,file("image/jpeg",1200).kind);
        assertEquals(LocalAttachment.Kind.IMAGE,file("IMAGE/PNG",1200).kind);
        assertEquals(LocalAttachment.Kind.VIDEO,file("video/mp4",32000000).kind);
        assertEquals(LocalAttachment.Kind.FILE,file("application/pdf",1024).kind);
    }
    @Test public void rejectUnknownFormatsAndOversizeBeforePreparing() {
        assertThrows(IOException.class,()->file("image/gif",123));
        assertThrows(IOException.class,()->file("image/png",8388609));
        assertThrows(IOException.class,()->file("video/mp4",33554433));
        assertThrows(IOException.class,()->file("application/pdf",16777217));
        assertThrows(IOException.class,()->file("application/pdf",0));
    }
}
