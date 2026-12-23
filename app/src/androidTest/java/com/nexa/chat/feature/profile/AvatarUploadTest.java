package com.nexa.chat.feature.profile;

import static org.junit.Assert.*;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.IOException;
import okio.Buffer;
import org.junit.Test;

public class AvatarUploadTest {
    @Test public void normalizedPreviewUsesOnlyVersionAndPng() throws Exception {
        Bitmap preview = Bitmap.createBitmap(5, 9, Bitmap.Config.ARGB_8888);
        var body = AvatarUpload.encode(preview).multipart(9007199254740993L);
        assertEquals(2, body.size());
        assertTrue(body.part(0).headers().get("Content-Disposition").contains("name=\"version\""));
        Buffer buffer = new Buffer();
        body.part(0).body().writeTo(buffer);
        assertEquals("9007199254740993", buffer.readUtf8());
        assertTrue(body.part(1).headers().get("Content-Disposition").contains("name=\"file\""));
        assertEquals("image/png", body.part(1).body().contentType().toString());
        body.part(1).body().writeTo(buffer);
        byte[] png = buffer.readByteArray();
        Bitmap decoded = BitmapFactory.decodeByteArray(png, 0, png.length);
        assertEquals(5, decoded.getWidth());
        assertEquals(9, decoded.getHeight());
    }

    @Test(expected = IOException.class) public void absentPreviewCannotUpload() throws Exception {
        AvatarUpload.encode(null);
    }

    @Test(expected = IllegalArgumentException.class) public void missingVersionCannotUpload() throws Exception {
        AvatarUpload.encode(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)).multipart(-1);
    }
}
