package com.nexa.chat.backend.media;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.time.Duration;
import java.time.Instant;
import javax.imageio.ImageIO;

/** Local binary staging. The future metadata writer owns authorization and publication. */
public final class LocalMediaStaging {
  public enum Kind { IMAGE, FILE, VIDEO }
  public enum Failure {
    UNSUPPORTED_MEDIA_TYPE, MEDIA_TOO_LARGE, INVALID_MEDIA, INVALID_CHECKSUM, CHECKSUM_MISMATCH
  }

  public record Limits(int imageBytes, int fileBytes, int videoBytes) {
    public Limits {
      if (imageBytes < 1 || fileBytes < 1 || videoBytes < 1) {
        throw new IllegalArgumentException("Media limits must be positive");
      }
    }

    public static Limits defaults() {
      return new Limits(8 * 1024 * 1024, 16 * 1024 * 1024, 32 * 1024 * 1024);
    }

    long forKind(Kind kind) {
      return switch (kind) {
        case IMAGE -> imageBytes;
        case FILE -> fileBytes;
        case VIDEO -> videoBytes;
      };
    }
  }

  public static final class Rejected extends IOException {
    private final Failure failure;

    private Rejected(Failure failure) {
      super(failure.name());
      this.failure = failure;
    }

    public Failure failure() { return failure; }
  }

  public record Metadata(UUID id, Kind kind, String contentType, long bytes, String sha256) {}

  public static final class Staged implements AutoCloseable {
    private final Path path;
    private final Metadata metadata;
    private final Path leasePath;
    private final FileChannel leaseChannel;
    private final FileLock lease;

    private Staged(Path path, Metadata metadata, Path leasePath, FileChannel leaseChannel, FileLock lease) {
      this.path = path;
      this.metadata = metadata;
      this.leasePath = leasePath;
      this.leaseChannel = leaseChannel;
      this.lease = lease;
    }

    public Metadata metadata() { return metadata; }

    public InputStream open() throws IOException {
      return Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS);
    }

    @Override
    public void close() throws IOException {
      try {
        Files.deleteIfExists(path);
      } finally {
        try {
          if (lease.isValid()) lease.release();
        } finally {
          leaseChannel.close();
          Files.deleteIfExists(leasePath);
        }
      }
    }
  }

  private static final Set<String> MP4_BRANDS = Set.of("isom", "iso2", "mp41", "mp42", "avc1");
  private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");
  private static final Pattern STAGING_NAME = Pattern.compile(
      "nexa-media-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}-.+\\.part");
  private final Path root;
  private final Limits limits;

  public LocalMediaStaging(Path directory, Limits limits) throws IOException {
    if (!directory.isAbsolute() || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
      throw new IOException("Media staging directory must be an existing absolute directory");
    }
    root = directory.toRealPath();
    this.limits = Objects.requireNonNull(limits);
  }

  public Staged stage(String contentType, InputStream body) throws IOException {
    return stage(contentType, body, null);
  }

  public Staged stageVerified(String contentType, String expectedSha256, InputStream body)
      throws IOException {
    if (expectedSha256 == null || !SHA256_HEX.matcher(expectedSha256).matches()) {
      throw new Rejected(Failure.INVALID_CHECKSUM);
    }
    return stage(contentType, body, HexFormat.of().parseHex(expectedSha256));
  }

  private Staged stage(String contentType, InputStream body, byte[] expectedSha256)
      throws IOException {
    Kind kind = switch (contentType == null ? "" : contentType) {
      case "image/png", "image/jpeg" -> Kind.IMAGE;
      case "application/pdf" -> Kind.FILE;
      case "video/mp4" -> Kind.VIDEO;
      default -> throw new Rejected(Failure.UNSUPPORTED_MEDIA_TYPE);
    };
    UUID id = UUID.randomUUID();
    Path path = Files.createTempFile(root, "nexa-media-" + id + "-", ".part");
    Path leasePath = path.resolveSibling(path.getFileName() + ".lease");
    FileChannel leaseChannel = null;
    FileLock lease = null;
    try {
      leaseChannel = FileChannel.open(leasePath, StandardOpenOption.CREATE_NEW,
          StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
      lease = leaseChannel.lock();
      var digest = sha256();
      long bytes = 0;
      try (var destination = Files.newOutputStream(path, LinkOption.NOFOLLOW_LINKS)) {
        byte[] buffer = new byte[8192];
        int size;
        while ((size = body.read(buffer)) != -1) {
          bytes += size;
          if (bytes > limits.forKind(kind)) throw new Rejected(Failure.MEDIA_TOO_LARGE);
          digest.update(buffer, 0, size);
          destination.write(buffer, 0, size);
        }
      }
      if (!matches(path, contentType)) throw new Rejected(Failure.INVALID_MEDIA);
      byte[] actualSha256 = digest.digest();
      if (expectedSha256 != null && !MessageDigest.isEqual(expectedSha256, actualSha256)) {
        throw new Rejected(Failure.CHECKSUM_MISMATCH);
      }
      return new Staged(path, new Metadata(id, kind, contentType, bytes,
          HexFormat.of().formatHex(actualSha256)), leasePath, leaseChannel, lease);
    } catch (IOException | RuntimeException | Error failure) {
      try {
        Files.deleteIfExists(path);
      } catch (IOException cleanup) {
        failure.addSuppressed(cleanup);
      }
      try { if (lease != null && lease.isValid()) lease.release(); }
      catch (IOException cleanup) { failure.addSuppressed(cleanup); }
      try { if (leaseChannel != null) leaseChannel.close(); }
      catch (IOException cleanup) { failure.addSuppressed(cleanup); }
      try { Files.deleteIfExists(leasePath); }
      catch (IOException cleanup) { failure.addSuppressed(cleanup); }
      throw failure;
    }
  }

  public record Cleanup(int examined, int deleted, int active, int failed) {}

  /**
   * Explicit operator action only. There is no assumed retention or scheduler. A sidecar
   * lease protects active uploads in this JVM and in other processes sharing the directory.
   * Only this implementation's generated names are candidates; symlinks are never followed.
   */
  public Cleanup cleanupAbandoned(String approvedPolicyId, Duration retention, int batchSize)
      throws IOException {
    if (approvedPolicyId == null || approvedPolicyId.isBlank() || retention == null
        || retention.isZero() || retention.isNegative() || retention.toMillis() < 1) {
      throw new IllegalArgumentException("An approved positive staging retention policy is required");
    }
    if (batchSize < 1 || batchSize > 1000) throw new IllegalArgumentException("Staging batch must be 1-1000");
    Instant cutoff = Instant.now().minus(retention);
    int examined = 0, deleted = 0, active = 0, failed = 0;
    try (var candidates = Files.newDirectoryStream(root, entry -> {
      String name = entry.getFileName().toString();
      return STAGING_NAME.matcher(name).matches()
          || name.endsWith(".lease") && STAGING_NAME.matcher(name.substring(0, name.length() - 6)).matches();
    })) {
      for (Path path : candidates) {
        if (examined++ >= batchSize) { examined--; break; }
        if (path.getFileName().toString().endsWith(".lease")) {
          int result = removeAbandonedLease(path, cutoff);
          if (result == 1) deleted++;
          else if (result == -1) active++;
          else if (result == -2) failed++;
          continue;
        }
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
            || !Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff)) continue;
        Path leasePath = path.resolveSibling(path.getFileName() + ".lease");
        boolean acquired = false;
        try (var channel = FileChannel.open(leasePath, StandardOpenOption.CREATE,
            StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
          try (var lock = channel.tryLock()) {
            if (lock == null) { active++; continue; }
            acquired = true;
            if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                && Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff)
                && Files.deleteIfExists(path)) deleted++;
          }
        } catch (OverlappingFileLockException inUse) {
          active++;
        } catch (IOException unavailable) {
          failed++;
        } finally {
          if (acquired) {
            try { Files.deleteIfExists(leasePath); }
            catch (IOException unavailable) { failed++; }
          }
        }
      }
    }
    return new Cleanup(examined, deleted, active, failed);
  }

  private static int removeAbandonedLease(Path leasePath, Instant cutoff) {
    String name = leasePath.getFileName().toString();
    Path dataPath = leasePath.resolveSibling(name.substring(0, name.length() - 6));
    try {
      if (!Files.isRegularFile(leasePath, LinkOption.NOFOLLOW_LINKS)
          || Files.exists(dataPath, LinkOption.NOFOLLOW_LINKS)
          || !Files.getLastModifiedTime(leasePath, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff)) return 0;
      try (var channel = FileChannel.open(leasePath, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
           var lock = channel.tryLock()) {
        if (lock == null) return -1;
        if (Files.exists(dataPath, LinkOption.NOFOLLOW_LINKS)) return 0;
      }
      return Files.deleteIfExists(leasePath) ? 1 : 0;
    } catch (OverlappingFileLockException active) {
      return -1;
    } catch (IOException unavailable) {
      return -2;
    }
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  private static boolean matches(Path path, String type) throws IOException {
    try (var file = new RandomAccessFile(path.toFile(), "r")) {
      return switch (type) {
        case "image/png" -> validPngChunks(path, file.length())
            && imageDimensions(path, "png");
        case "image/jpeg" -> file.length() >= 4 && file.readUnsignedShort() == 0xffd8
            && tail(file, new byte[]{(byte) 0xff, (byte) 0xd9}) && imageDimensions(path, "JPEG");
        case "application/pdf" -> pdf(file);
        case "video/mp4" -> mp4(file);
        default -> false;
      };
    }
  }

  // The upload digest covers the submitted bytes, including any pre-existing corruption.
  private static boolean validPngChunks(Path path, long length) throws IOException {
    try (var in = new DataInputStream(new BufferedInputStream(
        Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)))) {
      if (length < 8 || in.readLong() != 0x89504e470d0a1a0aL) return false;
      long remaining = length - 8;
      boolean hasData = false;
      var crc = new CRC32();
      byte[] buffer = new byte[8192];
      while (remaining >= 12) {
        int size = in.readInt();
        if (size < 0 || size > remaining - 12) return false;
        in.readFully(buffer, 0, 4);
        String type = new String(buffer, 0, 4, StandardCharsets.US_ASCII);
        if (remaining == length - 8) {
          if (!type.equals("IHDR") || size != 13) return false;
        } else if (type.equals("IHDR")) return false;
        crc.reset();
        crc.update(buffer, 0, 4);
        for (int left = size; left > 0; ) {
          int count = Math.min(left, buffer.length);
          in.readFully(buffer, 0, count);
          crc.update(buffer, 0, count);
          left -= count;
        }
        if (in.readInt() != (int) crc.getValue()) return false;
        remaining -= 12L + size;
        if (type.equals("IDAT") && size > 0) hasData = true;
        if (type.equals("IEND")) return size == 0 && remaining == 0 && hasData;
      }
      return false;
    }
  }

  private static boolean imageDimensions(Path path, String format) throws IOException {
    try (var data = ImageIO.createImageInputStream(path.toFile())) {
      if (data == null) return false;
      var readers = ImageIO.getImageReaders(data);
      if (!readers.hasNext()) return false;
      var reader = readers.next();
      try {
        if (!reader.getFormatName().equalsIgnoreCase(format)) return false;
        reader.setInput(data, true, true);
        int width = reader.getWidth(0);
        int height = reader.getHeight(0);
        return width > 0 && height > 0 && (long) width * height <= 16_000_000;
      } catch (javax.imageio.IIOException invalid) {
        return false;
      } finally {
        reader.dispose();
      }
    }
  }

  private static boolean pdf(RandomAccessFile file) throws IOException {
    if (file.length() < 13 || !ascii(file, 5).equals("%PDF-")) return false;
    int endSize = (int) Math.min(file.length(), 1024);
    file.seek(file.length() - endSize);
    return ascii(file, endSize).stripTrailing().endsWith("%%EOF");
  }

  private static boolean mp4(RandomAccessFile file) throws IOException {
    if (file.length() < 16) return false;
    long formatSize = Integer.toUnsignedLong(file.readInt());
    if (formatSize < 16 || formatSize > 4096 || formatSize > file.length()
        || (formatSize - 16) % 4 != 0 || !ascii(file, 4).equals("ftyp")) return false;
    boolean knownBrand = MP4_BRANDS.contains(ascii(file, 4));
    file.skipBytes(4);
    while (file.getFilePointer() < formatSize) knownBrand |= MP4_BRANDS.contains(ascii(file, 4));
    if (!knownBrand) return false;
    boolean moov = false;
    boolean mdat = false;
    while (file.getFilePointer() < file.length()) {
      long start = file.getFilePointer();
      if (file.length() - start < 8) return false;
      long size = Integer.toUnsignedLong(file.readInt());
      String name = ascii(file, 4);
      if (size < 8 || size > file.length() - start) return false;
      moov |= "moov".equals(name) && size > 8;
      mdat |= "mdat".equals(name) && size > 8;
      file.seek(start + size);
    }
    return moov && mdat;
  }

  private static String ascii(RandomAccessFile file, int length) throws IOException {
    byte[] data = new byte[length];
    file.readFully(data);
    return new String(data, StandardCharsets.US_ASCII);
  }

  private static boolean tail(RandomAccessFile file, byte[] expected) throws IOException {
    file.seek(file.length() - expected.length);
    byte[] actual = new byte[expected.length];
    file.readFully(actual);
    return MessageDigest.isEqual(expected, actual);
  }
}
