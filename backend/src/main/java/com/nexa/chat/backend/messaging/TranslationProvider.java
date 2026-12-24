package com.nexa.chat.backend.messaging;

import java.util.Locale;

/** Server-only boundary. No HTTP route, provider credentials or network client. */
interface TranslationProvider {
  boolean available();

  // Only the server-side authorized message loader may supply text.
  String translate(String authorizedText, Locale target);

  static TranslationProvider disabled() {
    return new TranslationProvider() {
      @Override public boolean available() { return false; }

      @Override public String translate(String authorizedText, Locale target) {
        throw new UnsupportedOperationException("Translation disabled");
      }
    };
  }
}
