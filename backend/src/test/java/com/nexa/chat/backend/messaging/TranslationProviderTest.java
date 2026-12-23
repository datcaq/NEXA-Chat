package com.nexa.chat.backend.messaging;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Locale;
import org.junit.jupiter.api.Test;

class TranslationProviderTest {
  @Test void disabledProviderNeverEchoesSourceText() {
    var provider = TranslationProvider.disabled();
    assertFalse(provider.available());
    var rejected = assertThrows(UnsupportedOperationException.class,
        () -> provider.translate("private example", Locale.ENGLISH));
    assertEquals("Translation disabled", rejected.getMessage());
  }
}
