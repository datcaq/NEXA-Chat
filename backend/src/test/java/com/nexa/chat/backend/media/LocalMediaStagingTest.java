package com.nexa.chat.backend.media;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.time.Duration;
import java.time.Instant;
import java.nio.file.attribute.FileTime;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalMediaStagingTest {
  @TempDir Path directory;

  @Test
  void rejectsPngWithoutImageDataEvenWithValidUploadDigest() throws Exception {
    byte[] png = smallPng();
    var truncated = new ByteArrayOutputStream();
    truncated.write(png, 0, 33); // Signature and complete IHDR.
    truncated.write(png, png.length - 12, 12); // IEND.
    rejectPng(truncated.toByteArray());
  }

  @Test
  void rejectsPngWithDamagedChunkCrcEvenWithValidUploadDigest() throws Exception {
    byte[] png = smallPng();
    png[png.length - 13] ^= 1; // CRC immediately preceding IEND.
    rejectPng(png);
  }

  private byte[] smallPng() throws IOException {
    var output = new ByteArrayOutputStream();
    assertTrue(ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", output));
    return output.toByteArray();
  }

  private void rejectPng(byte[] png) throws Exception {
    String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png));
    assertEquals(LocalMediaStaging.Failure.INVALID_MEDIA,
        assertThrows(LocalMediaStaging.Rejected.class, () -> {
          try (var ignored = staging().stageVerified("image/png", digest, input(png))) {}
        }).failure());
    assertEmpty();
  }

  @Test
  void stagesPngAndJpegWithVerifiedFactsAndDeletesOnClose() throws Exception {
    var staging = staging();
    for (String format : List.of("png", "jpeg")) {
      var output = new ByteArrayOutputStream();
      assertTrue(ImageIO.write(new BufferedImage(12, 8, BufferedImage.TYPE_INT_RGB), format, output));
      byte[] content = output.toByteArray();
      try (var blob = staging.stage("image/" + format, input(content))) {
        assertEquals(LocalMediaStaging.Kind.IMAGE, blob.metadata().kind());
        assertEquals(content.length, blob.metadata().bytes());
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)),
            blob.metadata().sha256());
        try (var stored = blob.open()) {
          assertArrayEquals(content, stored.readAllBytes());
        }
      }
    }
    assertEmpty();
  }

  @Test
  void recognizesPdfEnvelopeAndRejectsWrongClaimedMediaType() throws Exception {
    byte[] pdf = "%PDF-1.7\n1 0 obj <<>> endobj\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
    var staging = staging();
    try (var blob = staging.stage("application/pdf", input(pdf))) {
      assertEquals(LocalMediaStaging.Kind.FILE, blob.metadata().kind());
    }
    assertEquals(LocalMediaStaging.Failure.INVALID_MEDIA,
        assertThrows(LocalMediaStaging.Rejected.class,
            () -> staging.stage("image/png", input(pdf))).failure());
    assertEquals(LocalMediaStaging.Failure.UNSUPPORTED_MEDIA_TYPE,
        assertThrows(LocalMediaStaging.Rejected.class,
            () -> staging.stage("text/html", input(pdf))).failure());
    assertEmpty();
  }

  @Test
  void recognizesBoundedMp4ContainerAndRejectsTruncatedBox() throws Exception {
    byte[] media = contentsOfMp4();
    var staging = staging();
    try (var blob = staging.stage("video/mp4", input(media))) {
      assertEquals(LocalMediaStaging.Kind.VIDEO, blob.metadata().kind());
    }
    assertEquals(LocalMediaStaging.Failure.INVALID_MEDIA,
        assertThrows(LocalMediaStaging.Rejected.class, () ->
            staging.stage("video/mp4", new ByteArrayInputStream(media, 0, media.length - 1))).failure());
    assertEmpty();
  }

  @Test
  void rejectsOverLimitContentAndCleansUpInterruptedInput() throws Exception {
    var staging = new LocalMediaStaging(directory, new LocalMediaStaging.Limits(32, 32, 32));
    assertEquals(LocalMediaStaging.Failure.MEDIA_TOO_LARGE,
        assertThrows(LocalMediaStaging.Rejected.class,
            () -> staging.stage("video/mp4", input(new byte[33]))).failure());
    try (var interrupted = new InputStream() {
      @Override
      public int read() throws IOException { throw new IOException("Synthetic stream interrupted"); }
    }) {
      assertThrows(IOException.class, () -> staging.stage("application/pdf", interrupted));
    }
    assertEmpty();
  }

  @Test
  void comparesExpectedDigestAndRemovesRejectedUploads() throws Exception {
    byte[] pdf = "%PDF-1.7\n1 0 obj <<>> endobj\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
    var staging = staging();
    String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pdf));
    try (var blob = staging.stageVerified("application/pdf", digest, input(pdf))) {
      assertEquals(digest, blob.metadata().sha256());
    }
    assertEquals(LocalMediaStaging.Failure.CHECKSUM_MISMATCH,
        assertThrows(LocalMediaStaging.Rejected.class,
            () -> staging.stageVerified("application/pdf", "0".repeat(64), input(pdf))).failure());
    try (var unused = new InputStream() {
      @Override
      public int read() { throw new AssertionError("Invalid checksum should fail before reading bytes"); }
    }) {
      assertEquals(LocalMediaStaging.Failure.INVALID_CHECKSUM,
          assertThrows(LocalMediaStaging.Rejected.class,
              () -> staging.stageVerified("application/pdf", "not-a-digest", unused)).failure());
    }
    assertEmpty();
  }

  @Test
  void missingStorageDirectoryFailsClosed() throws Exception {
    assertThrows(IOException.class, () -> new LocalMediaStaging(
        directory.resolve("missing"), LocalMediaStaging.Limits.defaults()));
    assertEmpty();
  }

  @Test
  void cleanupRequiresApprovedPolicyAndProtectsLeasedActiveUpload() throws Exception {
    var staging = staging();
    byte[] pdf = "%PDF-1.7\n1 0 obj <<>> endobj\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
    try (var active = staging.stage("application/pdf", input(pdf))) {
      Path path;
      try (var files = Files.list(directory)) {
        path = files.filter(file -> file.toString().endsWith(".part")).findFirst().orElseThrow();
      }
      Files.setLastModifiedTime(path, FileTime.from(Instant.now().minus(Duration.ofDays(3))));
      assertThrows(IllegalArgumentException.class,
          () -> staging.cleanupAbandoned("", Duration.ofDays(1), 10));
      var cleaned = staging.cleanupAbandoned("synthetic-test-policy", Duration.ofDays(1), 10);
      assertEquals(1, cleaned.active());
      assertEquals(0, cleaned.deleted());
      try (var stored = active.open()) { assertArrayEquals(pdf, stored.readAllBytes()); }
    }
    assertEmpty();
  }

  @Test
  void cleanupRecoversAbandonedStagingAndLeavesUnrelatedFilesAndRecentUploads() throws Exception {
    var staging = staging();
    String prefix = "nexa-media-00000000-0000-4000-8000-000000000001-";
    Path abandoned = Files.writeString(directory.resolve(prefix + "abandoned.part"), "partial");
    Path orphanLease = Files.writeString(directory.resolve(prefix + "orphan.part.lease"), "");
    Path recent = Files.writeString(directory.resolve(prefix + "recent.part"), "partial");
    Path unrelated = Files.writeString(directory.resolve("operator-owned.part"), "keep");
    Files.setLastModifiedTime(abandoned, FileTime.from(Instant.now().minus(Duration.ofDays(3))));
    Files.setLastModifiedTime(orphanLease, FileTime.from(Instant.now().minus(Duration.ofDays(3))));
    Files.setLastModifiedTime(unrelated, FileTime.from(Instant.now().minus(Duration.ofDays(3))));
    var cleaned = staging.cleanupAbandoned("synthetic-test-policy", Duration.ofDays(1), 10);
    assertEquals(2, cleaned.deleted());
    assertEquals(0, cleaned.failed());
    assertFalse(Files.exists(abandoned));
    assertFalse(Files.exists(orphanLease));
    assertTrue(Files.exists(recent));
    assertEquals("keep", Files.readString(unrelated));
    assertFalse(Files.exists(abandoned.resolveSibling(abandoned.getFileName() + ".lease")));
    assertEquals(0, staging.cleanupAbandoned("synthetic-test-policy", Duration.ofDays(1), 10).deleted());
  }

  private LocalMediaStaging staging() throws IOException {
    return new LocalMediaStaging(directory, LocalMediaStaging.Limits.defaults());
  }

  private void assertEmpty() throws IOException {
    try (var files = Files.list(directory)) {
      assertEquals(0, files.count());
    }
  }

  private static ByteArrayInputStream input(byte[] bytes) { return new ByteArrayInputStream(bytes); }

  private static byte[] contentsOfMp4() throws IOException {
    var binary = new ByteArrayOutputStream();
    try (var writer = new DataOutputStream(binary)) {
      writer.writeInt(20);
      writer.writeBytes("ftyp");
      writer.writeBytes("isom");
      writer.writeInt(0);
      writer.writeBytes("mp42");
      writer.writeInt(9);
      writer.writeBytes("moov");
      writer.writeByte(0);
      writer.writeInt(9);
      writer.writeBytes("mdat");
      writer.writeByte(0);
    }
    return binary.toByteArray();
  }
}
