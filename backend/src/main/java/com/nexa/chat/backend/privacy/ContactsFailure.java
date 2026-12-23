package com.nexa.chat.backend.privacy;

enum ContactsFailure {
  INVALID_REQUEST(400, "Invalid request"),
  UNAUTHENTICATED(401, "Authentication required"),
  NOT_FOUND(404, "Resource not found"),
  CONFLICT(409, "Friend request conflicts with current state"),
  UNAVAILABLE(503, "Authority unavailable");

  final int status;
  final String message;

  ContactsFailure(int status, String message) {
    this.status = status;
    this.message = message;
  }

  Problem error() { return new Problem(this); }

  String code() { return this == UNAVAILABLE ? "AUTHORITY_UNAVAILABLE" : name(); }

  static final class Problem extends RuntimeException {
    final ContactsFailure failure;

    private Problem(ContactsFailure failure) { this.failure = failure; }
  }
}
