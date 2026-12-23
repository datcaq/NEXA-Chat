package com.nexa.chat.backend.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

class PasswordVerificationTest {
  private final UUID account = UUID.randomUUID();

  @Test
  void returnsServerAccountOnlyWhenThePasswordMatches() {
    PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    String storedHash = encoder.encode("candidate-password");
    PasswordVerification verification =
        new PasswordVerification(encoder, encoder.encode("different-fixture-password"));

    assertEquals(
        Optional.of(account), verification.verify("candidate-password", account, true, storedHash));
    assertTrue(verification.verify("wrong-password", account, true, storedHash).isEmpty());
  }

  @Test
  void unknownDisabledAndMissingHashPerformDummyCheckAndAlwaysDeny() {
    PasswordEncoder encoder = mock(PasswordEncoder.class);
    when(encoder.matches("candidate-password", "dummy-hash")).thenReturn(true);
    PasswordVerification verification = new PasswordVerification(encoder, "dummy-hash");

    assertTrue(verification.verify("candidate-password", null, true, "account-hash").isEmpty());
    assertTrue(verification.verify("candidate-password", account, false, "account-hash").isEmpty());
    assertTrue(verification.verify("candidate-password", account, true, null).isEmpty());
    assertTrue(verification.verify("candidate-password", account, true, " ").isEmpty());

    verify(encoder, times(4)).matches("candidate-password", "dummy-hash");
    verifyNoMoreInteractions(encoder);
  }

  @Test
  void unsupportedHashFormatCannotVerifyAnAccount() {
    PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    PasswordVerification verification =
        new PasswordVerification(encoder, encoder.encode("dummy-fixture-password"));

    assertTrue(verification.verify("candidate-password", account, true, "{unknown}hash").isEmpty());
  }

  @Test
  void absentPasswordDoesNotInvokeEncoder() {
    PasswordEncoder encoder = mock(PasswordEncoder.class);
    PasswordVerification verification = new PasswordVerification(encoder, "dummy-hash");

    assertTrue(verification.verify(null, account, true, "account-hash").isEmpty());
    assertTrue(verification.verify("", account, true, "account-hash").isEmpty());
    verifyNoInteractions(encoder);
  }

  @Test
  void encoderOutageCannotReturnAnIdentity() {
    PasswordEncoder encoder = mock(PasswordEncoder.class);
    when(encoder.matches("candidate-password", "account-hash"))
        .thenThrow(new IllegalStateException("encoder unavailable"));
    PasswordVerification verification = new PasswordVerification(encoder, "dummy-hash");

    assertThrows(
        IllegalStateException.class,
        () -> verification.verify("candidate-password", account, true, "account-hash"));
  }
}
