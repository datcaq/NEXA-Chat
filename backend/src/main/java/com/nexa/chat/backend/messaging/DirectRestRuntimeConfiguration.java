package com.nexa.chat.backend.messaging;

import com.nexa.chat.backend.messaging.DirectMessagingService.Send;
import com.nexa.chat.backend.privacy.AtomicOriginalDisclosure;
import com.nexa.chat.backend.privacy.PostgresDirectAdmission;
import com.nexa.chat.backend.privacy.PostgresHistoryVisibility;
import com.nexa.chat.backend.privacy.PostgresRelationshipReader;
import com.nexa.chat.backend.privacy.PostgresRelationshipWriter;
import com.nexa.chat.backend.privacy.RelationshipAuthority;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.time.Clock;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = {"nexa.messaging.direct-rest.enabled",
    "nexa.privacy.postgres-candidate.enabled", "nexa.auth.postgres-candidate.enabled"}, havingValue = "true")
class DirectRestRuntimeConfiguration {
  @FunctionalInterface
  interface TestConflictPause extends java.util.function.Consumer<Send> {}

  @Bean
  DirectMessagingController.Operations directOperations(
      JdbcTemplate jdbc, PlatformTransactionManager transactions, TransactionSessionFence sessions,
      PostgresRelationshipReader reader, RelationshipAuthority authority, PostgresRelationshipWriter writer,
      AtomicOriginalDisclosure disclosure, PostgresHistoryVisibility history, PostgresDirectAdmission admission,
      DirectRestCursor.Keys keys, Environment environment, ObjectProvider<TestConflictPause> testPause) {
    var policy = new PersistentDirectRestPolicy(jdbc, sessions, reader, authority, writer, disclosure,
        history, admission);
    var cursor = new DirectRestCursor(keys, Clock.systemUTC());
    if (environment.acceptsProfiles(Profiles.of("direct-disposable-test"))) {
      return new DirectRestOperations(jdbc, transactions, policy, cursor, testPause.getIfAvailable(() -> operation -> {}));
    }
    return new DirectRestOperations(jdbc, transactions, policy, cursor);
  }

  @Bean
  DirectRestCursor.Keys directCursorKeys(
      @Value("${nexa.messaging.direct-rest.cursor-key:}") String encoded,
      @Value("${nexa.messaging.direct-rest.cursor-key-id:}") String keyId,
      @Value("${nexa.messaging.direct-rest.cursor-prior-keys:}") String priorKeys) {
    if (encoded.isBlank() || keyId.isBlank()) throw new IllegalStateException("DIRECT cursor key and key ID required");
    int id = parseKeyId(keyId);
    SecretKey secret = parseKey(encoded);
    Map<Integer, SecretKey> verificationKeys = new HashMap<>();
    verificationKeys.put(id, secret);
    if (!priorKeys.isBlank()) {
      for (String entry : priorKeys.split(",", -1)) {
        String[] parts = entry.strip().split(":", 2);
        if (parts.length != 2) throw new IllegalStateException("Invalid DIRECT cursor verification key entry");
        int priorId = parseKeyId(parts[0]);
        if (verificationKeys.containsKey(priorId)) {
          throw new IllegalStateException("Duplicate DIRECT cursor key ID");
        }
        verificationKeys.put(priorId, parseKey(parts[1]));
      }
    }

    var issued = new DirectRestCursor.Key(id, secret);
    var keys = Map.copyOf(verificationKeys);
    return new DirectRestCursor.Keys() {
      public DirectRestCursor.Key current() { return issued; }
      public Optional<SecretKey> lookup(int requested) { return Optional.ofNullable(keys.get(requested)); }
    };
  }

  private static int parseKeyId(String value) {
    try {
      return Integer.parseUnsignedInt(value);
    } catch (NumberFormatException invalid) {
      throw new IllegalStateException("DIRECT cursor key ID must be an unsigned 32-bit integer");
    }
  }

  private static SecretKey parseKey(String encoded) {
    byte[] bytes;
    try {
      bytes = Base64.getDecoder().decode(encoded);
    } catch (IllegalArgumentException invalid) {
      throw new IllegalStateException("DIRECT cursor key must be valid Base64");
    }
    try {
      if (bytes.length != 32) throw new IllegalStateException("DIRECT cursor key must be 256 bits");
      return new SecretKeySpec(bytes, "AES");
    } finally {
      Arrays.fill(bytes, (byte) 0);
    }
  }
}
