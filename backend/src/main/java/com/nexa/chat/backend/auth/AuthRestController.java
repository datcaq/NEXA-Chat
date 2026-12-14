package com.nexa.chat.backend.auth;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.Enumeration;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
final class AuthRestController {
  static final String LOGIN = "/api/v1/auth/login";
  static final String PROFILE = "/api/v1/users/me";
  static final String REFRESH = "/api/v1/auth/refresh";
  static final String LOGOUT = "/api/v1/auth/logout";
  private final AuthRestService auth;

  AuthRestController(AuthRestService auth) {
    this.auth = auth;
  }

  @PostMapping(LOGIN)
  ResponseEntity<Login> login(@RequestBody JsonNode body) {
    String phone = field(body, 2, "phoneE164");
    String password = field(body, 2, "password");
    if (!AccountPasswordCheck.isCanonicalPhone(phone)) {
      throw Problem.INVALID_REQUEST.failure();
    }
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(auth.login(phone, password));
  }

  @GetMapping(PROFILE)
  ResponseEntity<Profile> profile(HttpServletRequest request) {
    Enumeration<String> headers = request.getHeaders(HttpHeaders.AUTHORIZATION);
    if (!headers.hasMoreElements()) {
      throw Problem.UNAUTHENTICATED.failure();
    }
    String bearer = headers.nextElement();
    if (headers.hasMoreElements() || !bearer.regionMatches(true, 0, "Bearer ", 0, 7)
        || bearer.substring(7).isBlank() || bearer.substring(7).chars().anyMatch(Character::isWhitespace)
        || bearer.indexOf(',') >= 0) {
      throw Problem.UNAUTHENTICATED.failure();
    }
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(auth.profile(bearer.substring(7)));
  }

  @PostMapping(REFRESH)
  ResponseEntity<Tokens> refresh(@RequestBody JsonNode body) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(auth.refresh(field(body, 1, "refreshToken")));
  }

  @PostMapping(LOGOUT)
  ResponseEntity<Void> logout(@RequestBody JsonNode body) {
    auth.logout(field(body, 1, "refreshToken"));
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  private static String field(JsonNode body, int size, String name) {
    JsonNode value = body.path(name);
    if (!body.isObject() || body.size() != size || !value.isTextual() || value.textValue().isEmpty()) {
      throw Problem.INVALID_REQUEST.failure();
    }
    return value.textValue();
  }

  @ExceptionHandler(AuthFailure.class)
  ResponseEntity<ErrorBody> problem(AuthFailure failure) {
    return error(failure.problem);
  }

  @ExceptionHandler({HttpMessageNotReadableException.class, HttpMediaTypeNotSupportedException.class})
  ResponseEntity<ErrorBody> invalidRequest() {
    return error(Problem.INVALID_REQUEST);
  }

  @ExceptionHandler(DataAccessException.class)
  ResponseEntity<ErrorBody> unavailable() {
    return error(Problem.SERVICE_UNAVAILABLE);
  }

  private static ResponseEntity<ErrorBody> error(Problem problem) {
    return ResponseEntity.status(problem.status).cacheControl(CacheControl.noStore())
        .body(new ErrorBody(problem.name(), problem.message, UUID.randomUUID()));
  }

  record User(UUID id, boolean profileComplete) {
    User { Objects.requireNonNull(id); }
  }

  record Login(User user, @JsonUnwrapped Tokens tokens) {}

  record Tokens(UUID sessionId, String accessToken,
      @JsonFormat(shape = JsonFormat.Shape.STRING) Instant accessExpiresAt, String refreshToken,
      @JsonFormat(shape = JsonFormat.Shape.STRING) Instant refreshExpiresAt) {
    @Override public String toString() { return "Auth credentials [redacted]"; }
  }

  record Avatar(UUID id, String contentType, int width, int height, long revision, Instant updatedAt) {}

  @JsonInclude(JsonInclude.Include.ALWAYS)
  record Profile(UUID id, String displayName, String bio, String avatarUrl,
      boolean profileComplete, long version,
      @JsonInclude(JsonInclude.Include.NON_NULL) Avatar avatar) {
    Profile(UUID id, String displayName, String bio, String avatarUrl, boolean profileComplete, long version) {
      this(id, displayName, bio, avatarUrl, profileComplete, version, null);
    }
    Profile {
      Objects.requireNonNull(id);
      if (version < 0) throw new IllegalArgumentException("Negative profile version");
    }
  }

  record ErrorBody(String code, String message, UUID requestId) {}

  enum Problem {
    INVALID_REQUEST(400, "Invalid request"),
    INVALID_CREDENTIALS(401, "Invalid credentials"),
    UNAUTHENTICATED(401, "Authentication required"),
    INVALID_REFRESH_TOKEN(401, "Invalid refresh token"),
    FORBIDDEN(403, "Access denied"),
    RATE_LIMITED(429, "Too many requests"),
    SERVICE_UNAVAILABLE(503, "Service unavailable");

    final int status;
    final String message;

    Problem(int status, String message) {
      this.status = status;
      this.message = message;
    }

    AuthFailure failure() { return new AuthFailure(this); }
  }

  static final class AuthFailure extends RuntimeException {
    private final Problem problem;

    private AuthFailure(Problem problem) {
      super(problem.message);
      this.problem = problem;
    }
  }
}
