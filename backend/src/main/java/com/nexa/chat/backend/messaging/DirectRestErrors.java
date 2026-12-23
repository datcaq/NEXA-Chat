package com.nexa.chat.backend.messaging;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;

/** Provisional D4-02 errors for the messaging controller, after resource authentication. */
enum DirectRestErrors {
  INVALID_REQUEST(400, "Invalid request"),
  REVISION_CONFLICT(409, "Preference revision changed"),
  INVALID_CURSOR(400, "Invalid cursor"),
  UNAUTHENTICATED(401, "Authentication required"),
  NOT_FOUND(404, "Resource not found"),
  IDEMPOTENCY_CONFLICT(409, "The message key is already bound"),
  CURSOR_EXPIRED(409, "Cursor expired"),
  MEMBERSHIP_CHANGED(409, "Conversation access changed"),
  SELF_CONVERSATION(422, "Choose another account"),
  VALIDATION_ERROR(422, "Invalid message"),
  AUTHORITY_UNAVAILABLE(503, "Authority unavailable"),
  UNAVAILABLE(503, "Service unavailable");

  private final int status;
  private final String message;

  DirectRestErrors(int status, String message) {
    this.status = status;
    this.message = message;
  }

  Failure failure() {
    return new Failure(this);
  }

  ResponseEntity<ErrorBody> response() {
    var response = ResponseEntity.status(status).cacheControl(CacheControl.noStore());
    if (this == UNAUTHENTICATED) response.header("WWW-Authenticate", "Bearer");
    return response.body(new ErrorBody(name(), message, UUID.randomUUID(), null, null));
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  record ErrorBody(String code, String message, UUID requestId, Object details,
                   Integer retryAfterSeconds) {}

  static final class Failure extends RuntimeException {
    private final DirectRestErrors error;

    private Failure(DirectRestErrors error) {
      super(error.name());
      this.error = error;
    }

    DirectRestErrors error() {
      return error;
    }
  }
}
