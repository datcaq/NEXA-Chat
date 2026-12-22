
package com.nexa.chat.feature.messaging.media;

import android.content.ContentResolver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.provider.OpenableColumns;
import android.util.Size;
import java.io.IOException;

final class LocalAttachmentReader {
    private static final Size PREVIEW_SIZE = new Size(256, 256);

    static final class Result {
        final Uri uri;
        final LocalAttachment metadata;
        final Bitmap thumbnail;

        Result(Uri uri, LocalAttachment metadata, Bitmap thumbnail) {
            this.uri = uri;
            this.metadata = metadata;
            this.thumbnail = thumbnail;
        }
    }

    private LocalAttachmentReader() {}

    static Result read(ContentResolver resolver, Uri uri, LocalAttachment.Kind kind,
            CancellationSignal signal) throws IOException {
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())
                || uri.getAuthority() == null || uri.getAuthority().isEmpty()) {
            throw new IOException("Content URI required");
        }

        String name = null;
        Long size = null;
        try (Cursor cursor = resolver.query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                null, null, null, signal)) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (nameColumn >= 0 && cursor.getType(nameColumn) == Cursor.FIELD_TYPE_STRING) {
                    name = cursor.getString(nameColumn);
                }
                if (sizeColumn >= 0 && cursor.getType(sizeColumn) == Cursor.FIELD_TYPE_INTEGER) {
                    size = cursor.getLong(sizeColumn);
                }
            }
        } catch (IllegalArgumentException | UnsupportedOperationException ignored) {
            // Some readable providers do not implement openable metadata.
        }

        signal.throwIfCanceled();
        String mime;
        try {
            mime = resolver.getType(uri);
        } catch (IllegalArgumentException | UnsupportedOperationException ignored) {
            mime = null;
        }
        var metadata = new LocalAttachment(kind, name, size, mime).forUpload();
        if (!metadata.matchesPicker()) throw new IOException("Unexpected local attachment type");

        try (var descriptor = resolver.openAssetFileDescriptor(uri, "r", signal)) {
            if (descriptor == null) throw new IOException("Missing local attachment");
            try (var stream = descriptor.createInputStream()) {
                LocalAttachment.requireReadableContent(stream);
            }
        }

        Bitmap thumbnail = null;
        boolean returned = false;

        try {
            if (metadata.kind != LocalAttachment.Kind.FILE && Build.VERSION.SDK_INT >= 29) {
                try {
                    thumbnail = resolver.loadThumbnail(uri, PREVIEW_SIZE, signal);
                } catch (IOException | IllegalArgumentException | UnsupportedOperationException ignored) {
                    // Keep readable content selectable even if the provider cannot supply a preview.
                }
            }

            signal.throwIfCanceled();

            if (thumbnail != null) {
                int width = thumbnail.getWidth();
                int height = thumbnail.getHeight();
                int largest = Math.max(width, height);
                int limit = PREVIEW_SIZE.getWidth();

                if (largest > limit) {
                    int boundedWidth = Math.max(
                            1, (int) ((long) width * limit / largest));

                    int boundedHeight = Math.max(
                            1, (int) ((long) height * limit / largest));

                    Bitmap bounded = Bitmap.createScaledBitmap(
                            thumbnail, boundedWidth, boundedHeight, true);

                    if (bounded != thumbnail) {
                        thumbnail.recycle();
                    }

                    thumbnail = bounded;
                }
            }

            signal.throwIfCanceled();

            Result result = new Result(uri, metadata, thumbnail);
            returned = true;
            return result;

        } finally {
            if (!returned && thumbnail != null) {
                thumbnail.recycle();
            }
        }
    }
}
