package com.nexa.chat.feature.messaging.media;

import static org.junit.Assert.*;

import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 29)
public class LocalAttachmentReaderTest {
    private static final Uri CONTENT = Uri.parse("content://local-attachment-test/item");

    @Rule public TemporaryFolder files = new TemporaryFolder(
            InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir());

    @Test public void readsDocumentWithNoProviderMetadata() throws Exception {
        File file = files.newFile();
        Files.write(file.toPath(), new byte[]{42});
        var result = read(new FixtureProvider(file, null, false), LocalAttachment.Kind.FILE);
        assertEquals(CONTENT, result.uri);
        assertEquals("", result.metadata.name);
        assertNull(result.metadata.size);
        assertNull(result.metadata.mime);
        assertNull(result.thumbnail);
    }

    @Test public void suppliesBoundedImageThumbnailFromContentUri() throws Exception {
        File file = files.newFile();
        Bitmap picture = Bitmap.createBitmap(384, 384, Bitmap.Config.ARGB_8888);
        try (var output = Files.newOutputStream(file.toPath())) {
            assertTrue(picture.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            picture.recycle();
        }

        var result = read(new FixtureProvider(file, "image/png", false), LocalAttachment.Kind.IMAGE);
        assertEquals("fixture", result.metadata.name);
        assertEquals(Long.valueOf(file.length()), result.metadata.size);
        assertNotNull(result.thumbnail);
        assertTrue(result.thumbnail.getWidth() <= 256);
        assertTrue(result.thumbnail.getHeight() <= 256);
        result.thumbnail.recycle();
    }

    @Test public void rejectsEmptyUnreadableAndNonContentUri() throws Exception {
        File empty = files.newFile();
        assertThrows(IOException.class, () -> read(
                new FixtureProvider(empty, null, false), LocalAttachment.Kind.FILE));
        assertThrows(SecurityException.class, () -> read(
                new FixtureProvider(empty, null, true), LocalAttachment.Kind.FILE));
        assertThrows(IOException.class, () -> LocalAttachmentReader.read(
                ContentResolver.wrap(new FixtureProvider(empty, null, false)),
                Uri.fromFile(empty), LocalAttachment.Kind.FILE, new CancellationSignal()));
    }

    private static LocalAttachmentReader.Result read(FixtureProvider provider, LocalAttachment.Kind kind)
            throws IOException {
        return LocalAttachmentReader.read(ContentResolver.wrap(provider), CONTENT, kind, new CancellationSignal());
    }

    private static final class FixtureProvider extends ContentProvider {
        private final File file;
        private final String mime;
        private final boolean revoked;

        FixtureProvider(File file, String mime, boolean revoked) {
            this.file = file;
            this.mime = mime;
            this.revoked = revoked;
        }

        @Override public boolean onCreate() { return true; }
        @Override public String getType(Uri uri) { return mime; }

        @Override public Cursor query(Uri uri, String[] projection, String selection,
                String[] args, String sort) {
            if (mime == null) return null;
            var cursor = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
            cursor.addRow(new Object[]{"fixture", file.length()});
            return cursor;
        }

        @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            if (revoked) throw new SecurityException("Fixture read permission revoked");
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        }

        @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
        @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
            throw new UnsupportedOperationException();
        }
        @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    }
}
