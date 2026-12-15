package com.nexa.chat.feature.profile;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import androidx.exifinterface.media.ExifInterface;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

// Local preview memory budget only. This does not define an upload policy.
final class AvatarPreview {
    static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int EDGE = 512;

    static byte[] read(InputStream input) throws IOException {
        return read(input, MAX_BYTES);
    }

    private static byte[] read(InputStream input, int limit) throws IOException {
        if (input == null) throw new IOException();
        var bytes = new ByteArrayOutputStream();
        byte[] chunk = new byte[16384];
        for (int n; (n = input.read(chunk)) != -1;) {
            if (n == 0 || n > limit - bytes.size() || Thread.currentThread().isInterrupted())
                throw new IOException();
            bytes.write(chunk, 0, n);
        }
        if (bytes.size() == 0) throw new IOException();
        return bytes.toByteArray();
    }

    static Bitmap decode(InputStream input) throws IOException {
        return decode(read(input), null);
    }

    static Bitmap fromServer(InputStream input, String mime) throws IOException {
        if (!"image/png".equals(mime) && !"image/jpeg".equals(mime)) throw new IOException();
        return decode(read(input, 2097152), mime);
    }

    private static Bitmap decode(byte[] data, String mime) throws IOException {
        var options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, options);
        int edge = Math.max(options.outWidth, options.outHeight);
        if (mime != null && (edge > 4096 || !mime.equals(options.outMimeType))) throw new IOException();
        if (options.outWidth <= 0 || options.outHeight <= 0 || edge > 16384
                || (long) options.outWidth * options.outHeight > 64000000L) throw new IOException();
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (edge > EDGE * options.inSampleSize) options.inSampleSize *= 2;
        Bitmap image = BitmapFactory.decodeByteArray(data, 0, data.length, options);
        if (image == null) throw new IOException();
        var exif = new ExifInterface(new ByteArrayInputStream(data));
        var matrix = new Matrix();
        switch (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: matrix.setScale(-1, 1); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: matrix.setScale(1, -1); break;
            case ExifInterface.ORIENTATION_ROTATE_90: matrix.setRotate(90); break;
            case ExifInterface.ORIENTATION_ROTATE_180: matrix.setRotate(180); break;
            case ExifInterface.ORIENTATION_ROTATE_270: matrix.setRotate(270); break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                matrix.setRotate(90);
                matrix.postScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                matrix.setRotate(90);
                matrix.postScale(1, -1);
                break;
            default: return image;
        }
        return Bitmap.createBitmap(image, 0, 0, image.getWidth(), image.getHeight(), matrix, true);
    }
}
