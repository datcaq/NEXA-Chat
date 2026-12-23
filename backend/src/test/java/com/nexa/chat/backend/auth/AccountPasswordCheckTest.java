package com.nexa.chat.backend.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

class AccountPasswordCheckTest {
  private static final String PHONE = "+442079460958";
  private final UUID id = UUID.randomUUID();
  private final AccountPasswordCheck.AccountLookup accounts =
      mock(AccountPasswordCheck.AccountLookup.class);
  private final PasswordEncoder encoder = mock(PasswordEncoder.class);
  private final AccountPasswordCheck check =
      new AccountPasswordCheck(accounts, new PasswordVerification(encoder, "dummy-hash"));

  @Test
  void returnsOnlyTheUuidFromTheServerLookup() {
    when(accounts.findByCanonicalPhone(PHONE))
        .thenReturn(Optional.of(new AccountPasswordCheck.Account(id, true, "account-hash")));
    when(encoder.matches("fixture", "account-hash")).thenReturn(true);

    assertEquals(Optional.of(id), check.verify(PHONE, "fixture"));
  }

  @Test
  void wrongPasswordDoesNotFallThroughToDummyCheck() {
    when(accounts.findByCanonicalPhone(PHONE))
        .thenReturn(Optional.of(new AccountPasswordCheck.Account(id, true, "account-hash")));

    assertTrue(check.verify(PHONE, "wrong").isEmpty());
    verify(encoder).matches("wrong", "account-hash");
    verifyNoMoreInteractions(encoder);
  }

  @Test
  void unknownAndIneligibleAccountsBothDenyAfterOneDummyCheckEach() {
    when(accounts.findByCanonicalPhone(PHONE)).thenReturn(Optional.empty())
        .thenReturn(Optional.of(new AccountPasswordCheck.Account(id, false, "account-hash")));
    when(encoder.matches("fixture", "dummy-hash")).thenReturn(true);

    assertTrue(check.verify(PHONE, "fixture").isEmpty());
    assertTrue(check.verify(PHONE, "fixture").isEmpty());
    verify(encoder, times(2)).matches("fixture", "dummy-hash");
    verifyNoMoreInteractions(encoder);
  }

  @Test
  void malformedPhoneAndMissingPasswordDoNotReachPersistence() {
    for (String phone : new String[] {null, "02079460958", "+044", "+44 20 7946 0958",
        "+1234567890123456"}) {
      assertTrue(check.verify(phone, "fixture").isEmpty());
    }
    assertTrue(check.verify(PHONE, "").isEmpty());
    verifyNoInteractions(accounts, encoder);
  }

  @Test
  void lookupFailureCannotEstablishIdentity() {
    when(accounts.findByCanonicalPhone(PHONE)).thenThrow(new IllegalStateException());

    assertThrows(IllegalStateException.class, () -> check.verify(PHONE, "fixture"));
    verifyNoInteractions(encoder);
  }
}
