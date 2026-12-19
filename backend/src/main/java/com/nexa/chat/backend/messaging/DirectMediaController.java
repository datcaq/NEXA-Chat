package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRestContracts.canonicalUuid;
import static com.nexa.chat.backend.messaging.DirectRestErrors.INVALID_REQUEST;

import com.nexa.chat.backend.media.LocalMediaStaging;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@Profile({"direct-disposable-test","serving-candidate"})
@ConditionalOnProperty(name = {"nexa.media.direct-candidate.enabled",
    "nexa.auth.postgres-candidate.enabled", "nexa.privacy.postgres-candidate.enabled",
    "nexa.messaging.direct-rest.enabled"}, havingValue = "true")
@RequestMapping("/api/v1/conversations/{conversation}")
class DirectMediaController {
  private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(DirectMediaController.class);
  interface TransferWitness {
    void flushed(UUID attachment, int chunk) throws IOException;
  }

  private final DirectMediaR1 media;
  private final TransferWitness witness;

  DirectMediaController(DirectMediaR1 media, ObjectProvider<TransferWitness> witness) {
    this.media = media;
    this.witness = witness.getIfAvailable(() -> (attachment, chunk) -> {});
  }

  @PostMapping("/attachments")
  ResponseEntity<?> upload(@PathVariable String conversation, Authentication authentication,
      HttpServletRequest http) throws IOException {
    var actor = DirectVerifiedPrincipal.from(authentication);
    var request = new DirectMediaR1.Upload(id(conversation), id(http.getHeader("X-Direct-Authority-Id")),
        id(http.getHeader("Idempotency-Key")), http.getContentType(),
        filename(http.getHeader("X-File-Name")), http.getHeader("X-Content-SHA256"));
    var result = media.upload(actor, request, http.getInputStream());
    return ResponseEntity.status(result.created() ? 201 : 200).cacheControl(CacheControl.noStore())
        .body(result.metadata());
  }

  @RequestMapping(value = "/messages/{message}/attachments/{attachment}",
      method = {RequestMethod.GET, RequestMethod.HEAD})
  ResponseEntity<StreamingResponseBody> download(@PathVariable String conversation, @PathVariable String message,
      @PathVariable String attachment, Authentication authentication, HttpServletRequest http) {
    var actor = DirectVerifiedPrincipal.from(authentication);
    var admitted = media.admitDownload(actor, id(conversation), id(message), id(attachment));
    var metadata = admitted.metadata();
    var response = ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .contentType(MediaType.parseMediaType(metadata.mimeType())).contentLength(metadata.sizeBytes())
        .header("X-Content-Type-Options", "nosniff")
        .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
            .filename(metadata.originalFileName(), StandardCharsets.UTF_8).build().toString());
    if ("HEAD".equals(http.getMethod())) return response.build();
    if (http.getProtocol().startsWith("HTTP/1.")) response.header(HttpHeaders.CONNECTION, "close");
    StreamingResponseBody stream = output -> {
      int count = Math.toIntExact((metadata.sizeBytes() + DirectMediaR1.CHUNK_BYTES - 1)
          / DirectMediaR1.CHUNK_BYTES);
      for (int chunk = 0; chunk < count; chunk++) {
        byte[] bytes;
        try {
          bytes = media.downloadChunk(actor, admitted, chunk);
        } catch (DirectRestErrors.Failure denied) {
          LOG.info("DIRECT Media transfer stopped at a chunk admission boundary ({})", denied.error());
          return;
        }
        output.write(bytes);
        output.flush();
        witness.flushed(metadata.attachmentId(), chunk);
      }
    };
    return response.body(stream);
  }

  @ExceptionHandler(DirectRestErrors.Failure.class)
  ResponseEntity<?> authorityError(DirectRestErrors.Failure failure) {
    return switch (failure.error()) {
      case UNAUTHENTICATED -> error(401, "UNAUTHENTICATED", "Authentication required");
      case NOT_FOUND -> error(404, "NOT_FOUND", "Resource not found");
      case IDEMPOTENCY_CONFLICT -> error(409, "IDEMPOTENCY_CONFLICT", "Upload key is already bound");
      case INVALID_REQUEST -> error(400, "INVALID_REQUEST", "Invalid request");
      default -> error(503, "AUTHORITY_UNAVAILABLE", "Authority unavailable");
    };
  }

  @ExceptionHandler(DirectMediaR1.CapacityExceeded.class)
  ResponseEntity<?> capacityExceeded() {
    return error(429,"RATE_LIMITED","Storage budget exhausted");
  }

  @ExceptionHandler(LocalMediaStaging.Rejected.class)
  ResponseEntity<?> invalidMedia(LocalMediaStaging.Rejected rejected) {
    return switch (rejected.failure()) {
      case INVALID_CHECKSUM -> error(400, "INVALID_REQUEST", "Invalid request");
      case MEDIA_TOO_LARGE -> error(413, "MEDIA_TOO_LARGE", "Attachment is too large");
      case UNSUPPORTED_MEDIA_TYPE -> error(415, "UNSUPPORTED_MEDIA_TYPE", "Unsupported media type");
      case INVALID_MEDIA -> error(422, "INVALID_MEDIA", "Invalid media");
      case CHECKSUM_MISMATCH -> error(422, "CHECKSUM_MISMATCH", "Invalid digest");
    };
  }

  @ExceptionHandler(IOException.class)
  ResponseEntity<?> ioFailure(jakarta.servlet.http.HttpServletResponse response)
      throws IOException {
    if (response.isCommitted()) throw new IOException("Attachment transfer stopped");
    return error(503, "AUTHORITY_UNAVAILABLE", "Authority unavailable");
  }

  private static ResponseEntity<?> error(int status, String code, String message) {
    var response = ResponseEntity.status(status).cacheControl(CacheControl.noStore());
    if (status == 401) response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
    return response.body(Map.of("code", code, "message", message, "requestId", UUID.randomUUID()));
  }

  private static UUID id(String value) {
    return canonicalUuid(value, INVALID_REQUEST);
  }

  static String filename(String encoded) {
    if (encoded == null || encoded.isEmpty() || encoded.length() > 768) throw INVALID_REQUEST.failure();
    var bytes = new ByteArrayOutputStream();
    for (int i = 0; i < encoded.length(); i++) {
      char c = encoded.charAt(i);
      if (c == '%' && i + 2 < encoded.length()) {
        int high = Character.digit(encoded.charAt(i + 1), 16);
        int low = Character.digit(encoded.charAt(i + 2), 16);
        if (high < 0 || low < 0 || encoded.charAt(i + 1) > 127 || encoded.charAt(i + 2) > 127) {
          throw INVALID_REQUEST.failure();
        }
        bytes.write((high << 4) | low);
        i += 2;
      } else if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9'
          || c == '-' || c == '_' || c == '.' || c == '~') {
        bytes.write(c);
      } else {
        throw INVALID_REQUEST.failure();
      }
    }
    if (bytes.size() > 255) throw INVALID_REQUEST.failure();
    try {
      String name = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
      if (name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
          || name.codePoints().anyMatch(Character::isISOControl)) throw INVALID_REQUEST.failure();
      return name;
    } catch (CharacterCodingException invalid) {
      throw INVALID_REQUEST.failure();
    }
  }
}
