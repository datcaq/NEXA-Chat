package com.nexa.chat.feature.profile;

import android.graphics.Bitmap;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.RequestBody;

/** Immutable upload from the EXIF-normalized picker preview. No original URI or metadata. */
final class AvatarUpload {
    private final byte[] png;

    private AvatarUpload(byte[] png) {
        this.png = png;
    }

    // Run off the UI thread, then recheck the original scope and preview generation.
    static AvatarUpload encode(Bitmap preview) throws IOException {
        if (preview == null || preview.isRecycled() || preview.getWidth() > 1024
                || preview.getHeight() > 1024) throw new IOException("Invalid preview");
        var bytes = new ByteArrayOutputStream();
        if (!preview.compress(Bitmap.CompressFormat.PNG, 100, bytes)
                || bytes.size() == 0 || bytes.size() > 2097152) throw new IOException("Invalid image size");
        return new AvatarUpload(bytes.toByteArray());
    }

    MultipartBody multipart(long version) {
        if (version < 0) throw new IllegalArgumentException();
        return new MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("version", Long.toString(version))
                .addFormDataPart("file", "avatar.png", RequestBody.create(png, MediaType.get("image/png")))
                .build();
    }
}
