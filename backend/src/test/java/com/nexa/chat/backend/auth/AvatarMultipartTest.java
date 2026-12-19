package com.nexa.chat.backend.auth;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class AvatarMultipartTest {
  @Test void missingConfigIsNotOversize() {
    assertEquals(503, UserApi.multipartFailure(new IllegalStateException()).status);
    assertEquals(503, UserApi.multipartFailure(new java.io.IOException()).status);
  }
  @Test void malformedAndVerifiedLimitAreDistinct() {
    assertEquals(400, UserApi.multipartFailure(new jakarta.servlet.ServletException()).status);
    assertEquals(413, UserApi.multipartFailure(new IllegalStateException(
        new org.springframework.web.multipart.MaxUploadSizeExceededException(42))).status);
  }
}
