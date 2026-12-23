package com.nexa.chat.backend.auth;

import jakarta.servlet.http.Part;
import java.io.*;
import java.util.concurrent.Semaphore;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Decode bounded pixels before taking any database locks. Never retain source metadata. */
record AvatarImage(String type, int width, int height, byte[] bytes) {
  static final int LIMIT = 2 * 1024 * 1024;
  private static final Semaphore DECODERS = new Semaphore(1);

  static AvatarImage read(Part file) {
    String type = file.getContentType();
    boolean png = "image/png".equals(type);
    if (!png && !"image/jpeg".equals(type)) throw new UserApi.Failure(415, "UNSUPPORTED_MEDIA_TYPE");
    if (!DECODERS.tryAcquire()) throw new UserApi.Failure(429, "RATE_LIMITED");
    try (var stream = file.getInputStream()) {
      byte[] raw = stream.readNBytes(LIMIT + 1);
      if (raw.length > LIMIT) throw large();
      if (raw.length < 12) throw invalid();
      var header = java.nio.ByteBuffer.wrap(raw);
      if (png ? header.getLong() != 0x89504e470d0a1a0aL || header.getLong(raw.length-8) != 0x49454e44ae426082L
          : header.getShort() != (short) 0xffd8 || header.getShort(raw.length-2) != (short) 0xffd9)
        throw invalid();
      if (png) verifyChunks(header);
      try (var in = new MemoryCacheImageInputStream(new ByteArrayInputStream(raw))) {
        var readers = ImageIO.getImageReaders(in);
        if (!readers.hasNext()) throw invalid();
        var reader = readers.next();
        try {
          reader.setInput(in, true, true);
          reader.addIIOReadWarningListener((source, warning) -> { throw invalid(); });
          int w = reader.getWidth(0), h = reader.getHeight(0);
          String format = png ? "png" : "jpeg";
          if (w < 1 || w > 4096 || h < 1 || h > 4096 || !format.equalsIgnoreCase(reader.getFormatName()))
            throw invalid();
          var image = reader.read(0);
          if (image == null || image.getWidth() != w || image.getHeight() != h) throw invalid();
          var bytes = new ByteArrayOutputStream();
          try (var out = new javax.imageio.stream.MemoryCacheImageOutputStream(bytes) {
            @Override public void write(byte[] b, int off, int len) throws IOException {
              if (getStreamPosition() + len > LIMIT) throw large();
              super.write(b, off, len);
            }
            @Override public void write(int value) throws IOException {
              if (getStreamPosition() >= LIMIT) throw large();
              super.write(value);
            }
          }) {
            var writer = ImageIO.getImageWritersByFormatName(format).next();
            try {
              writer.setOutput(out);
              writer.write(image);
            } finally { writer.dispose(); }
          }
          if (bytes.size() > LIMIT) throw large();
          return new AvatarImage(type, w, h, bytes.toByteArray());
        } finally { reader.dispose(); }
      }
    } catch (UserApi.Failure failure) {
      throw failure;
    } catch (IOException | RuntimeException malformed) {
      throw invalid();
    } finally { DECODERS.release(); }
  }

  private static void verifyChunks(java.nio.ByteBuffer data) {
    data.position(8);
    var crc = new java.util.zip.CRC32();
    while (data.remaining() >= 12) {
      int length = data.getInt();
      if (length < 0 || length > data.remaining() - 8) throw invalid();
      int start = data.position();
      int type = data.getInt();
      // No compressed metadata or animation streams in this static-image endpoint.
      if (type == 0x69434350 || type == 0x7a545874 || type == 0x69545874 || type == 0x6163544c)
        throw invalid();
      crc.reset();
      crc.update(data.array(),start,length+4);
      data.position(start+length+4);
      if ((int)crc.getValue() != data.getInt()) throw invalid();
      if (type == 0x49454e44) {
        if (length != 0 || data.hasRemaining()) throw invalid();
        return;
      }
    }
    throw invalid();
  }

  private static UserApi.Failure invalid() { return new UserApi.Failure(422, "INVALID_IMAGE"); }
  private static UserApi.Failure large() { return new UserApi.Failure(413, "PAYLOAD_TOO_LARGE"); }
}
