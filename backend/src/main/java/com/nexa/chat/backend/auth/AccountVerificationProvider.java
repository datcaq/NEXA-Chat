package com.nexa.chat.backend.auth;

/** Implementations enqueue privately, never log the secret or block on network delivery. */
public interface AccountVerificationProvider {
  void enqueue(String canonicalPhone, String purpose, String secret);
}
