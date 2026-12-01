package com.nexa.chat.backend.auth;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/** Resolves a server account and verifies its password without issuing a session. */
final class AccountPasswordCheck {
  private static final Pattern CANONICAL_PHONE = Pattern.compile("[+][1-9][0-9]{1,14}");
  private final AccountLookup accounts;
  private final PasswordVerification verification;

  AccountPasswordCheck(AccountLookup accounts, PasswordVerification verification) {
    this.accounts = Objects.requireNonNull(accounts);
    this.verification = Objects.requireNonNull(verification);
  }

  /** Checks canonical shape. Numbering-plan validation belongs at the entry point. */
  Optional<UUID> verify(String phoneE164, CharSequence password) {
    if (!isCanonicalPhone(phoneE164)
        || password == null || password.length() == 0) {
      return Optional.empty();
    }
    Account account = accounts.findByCanonicalPhone(phoneE164).orElse(null);
    if (account == null) {
      return verification.verify(password, null, false, null);
    }
    return verification.verify(password, account.id, account.maySignIn, account.hash);
  }

  static boolean isCanonicalPhone(String phone) {
    return phone != null && CANONICAL_PHONE.matcher(phone).matches();
  }

  interface AccountLookup {
    Optional<Account> findByCanonicalPhone(String phoneE164);
  }

  static final class Account {
    private final UUID id;
    private final boolean maySignIn;
    private final String hash;

    Account(UUID id, boolean maySignIn, String hash) {
      this.id = Objects.requireNonNull(id);
      this.maySignIn = maySignIn;
      this.hash = hash;
    }
  }
}
