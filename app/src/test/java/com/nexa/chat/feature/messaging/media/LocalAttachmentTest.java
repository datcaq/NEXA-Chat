package com.nexa.chat.feature.messaging.media;

import static org.junit.Assert.*;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

public class LocalAttachmentTest {
    @Test public void transferRequiresSupportedMetadataAndBounds() throws Exception {
        new LocalAttachment(LocalAttachment.Kind.IMAGE, "a.png", 8388608L, "IMAGE/PNG").requireUploadable();
        new LocalAttachment(LocalAttachment.Kind.FILE, "a.pdf", null, "application/pdf").requireUploadable();
        new LocalAttachment(LocalAttachment.Kind.VIDEO, "v.mp4", 33554432L, "video/mp4").requireUploadable();
        for (var item : new LocalAttachment[]{
                new LocalAttachment(LocalAttachment.Kind.IMAGE, "a.png", 8388609L, "image/png"),
                new LocalAttachment(LocalAttachment.Kind.FILE, "a.pdf", 0L, "application/pdf"),
                new LocalAttachment(LocalAttachment.Kind.FILE, "../a.pdf", 5L, "application/pdf"),
                new LocalAttachment(LocalAttachment.Kind.FILE, "a.pdf", 5L, "text/plain"),
                new LocalAttachment(LocalAttachment.Kind.VIDEO, "a.mp4", 1L, null)})
            assertThrows(IOException.class, item::requireUploadable);
    }

    @Test public void imageSelectionPublishesLocalMetadata() {
        var item = new LocalAttachment(LocalAttachment.Kind.IMAGE, "image.png", 24L, " IMAGE/PNG ");
        assertEquals("image/png", item.mime);
        assertSelected(item);
    }

    @Test public void fileSelectionAllowsGenericTypesAndLargeSize() {
        var item = new LocalAttachment(LocalAttachment.Kind.FILE, "report.pdf", Long.MAX_VALUE, "application/pdf");
        assertEquals(Long.valueOf(Long.MAX_VALUE), item.size);
        assertSelected(item);
    }

    @Test public void videoSelectionAcceptsVideoAndRejectsImage() {
        assertSelected(new LocalAttachment(LocalAttachment.Kind.VIDEO, "clip.mp4", 90L, "video/mp4"));
        assertFalse(new LocalAttachment(LocalAttachment.Kind.VIDEO, "image.png", 24L, "image/png").matchesPicker());
    }

    @Test public void missingAndMalformedMetadataHaveSafeFallbacks() {
        var item = new LocalAttachment(LocalAttachment.Kind.FILE, " \u202e\n ", -1L, "not a MIME type");
        assertEquals("", item.name);
        assertNull(item.size);
        assertNull(item.mime);
        assertTrue(item.matchesPicker());
        var namelessImage = new LocalAttachment(LocalAttachment.Kind.IMAGE, null, null, null);
        assertTrue(namelessImage.matchesPicker());
    }

    @Test public void contentProbeReadsOnlyOneByte() throws Exception {
        class HugeStream extends InputStream {
            int reads;
            @Override public int read() {
                if (++reads > 1) throw new AssertionError("Read beyond the local probe");
                return 5;
            }
        }
        var stream = new HugeStream();
        LocalAttachment.requireReadableContent(stream);
        assertEquals(1, stream.reads);
    }

    @Test public void contentProbeRejectsEmptyAndPropagatesAccessFailure() {
        assertThrows(IOException.class, () -> LocalAttachment.requireReadableContent(null));
        assertThrows(IOException.class, () -> LocalAttachment.requireReadableContent(InputStream.nullInputStream()));
        assertThrows(SecurityException.class, () -> LocalAttachment.requireReadableContent(new InputStream() {
            @Override public int read() { throw new SecurityException("fixture revoked"); }
        }));
    }

    @Test public void cancellationAndRemovalRetirePendingWorkAndDropSelection() {
        var state = new LocalAttachmentSelection<String>(() -> true);
        long cancelled = state.begin();
        state.cancel();
        assertFalse(state.finish(cancelled, "older result"));
        assertNull(state.selected());
        assertEquals(LocalAttachmentSelection.Status.CANCELLED, state.status());

        assertTrue(state.finish(state.begin(), "selection"));
        state.cancel();
        assertNull(state.selected());
    }

    @Test public void replacementAndScopeRetirementRejectLateCompletion() {
        var current = new AtomicBoolean(true);
        var state = new LocalAttachmentSelection<String>(current::get);
        long old = state.begin();
        long replacement = state.begin();
        assertFalse(state.finish(old, "previous result"));
        current.set(false);
        assertFalse(state.finish(replacement, "previous account"));
        assertNull(state.selected());
        assertEquals(-1, state.begin());
        state.close();
        current.set(true);
        assertFalse(state.active());
    }

    @Test public void readingStatusDoesNotRestartPreparationOrResettle() {
        var state = new LocalAttachmentSelection<String>(() -> true);
        long id = state.begin();
        assertEquals(LocalAttachmentSelection.Status.PREPARING, state.status());
        assertEquals(LocalAttachmentSelection.Status.PREPARING, state.status());
        assertTrue(state.finish(id, "local"));
        assertFalse(state.finish(id, "duplicate"));
        assertEquals("local", state.selected());
        assertEquals(LocalAttachmentSelection.Status.SELECTED, state.status());
        assertTrue(state.finish(state.begin(), null));
        assertEquals(LocalAttachmentSelection.Status.FAILED, state.status());
        assertNull(state.selected());
    }

    private static void assertSelected(LocalAttachment item) {
        assertTrue(item.matchesPicker());
        var state = new LocalAttachmentSelection<LocalAttachment>(() -> true);
        assertTrue(state.finish(state.begin(), item));
        assertSame(item, state.selected());
        assertEquals(LocalAttachmentSelection.Status.SELECTED, state.status());
    }
}
