package com.nexa.chat.backend.auth;

import com.nexa.chat.backend.security.SessionAuthority;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.transaction.PlatformTransactionManager;

/** Explicit opt-in for disposable deployments. Does not create or migrate a schema. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "nexa.auth.postgres-candidate.enabled", havingValue = "true")
class PostgresAuthConfiguration {
  @Bean
  PostgresAuthStore postgresAuthStore(
      DataSource dataSource, PlatformTransactionManager transactionManager) {
    return new PostgresAuthStore(dataSource, transactionManager, Clock.systemUTC());
  }

  @Bean
  TransactionSessionFence transactionSessionFence(PostgresAuthStore store) {
    return store::lockCurrentSession;
  }

  @Bean
  AccountPasswordCheck postgresAccountPasswordCheck(PostgresAuthStore store) {
    var encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    return new AccountPasswordCheck(store,
        new PasswordVerification(encoder, encoder.encode(UUID.randomUUID().toString())));
  }

  @Bean
  SessionAuthority postgresSessionAuthority(PostgresAuthStore store) {
    return store.authority();
  }

  @Bean
  AccessTokens postgresAccessTokens(SessionAuthority authority,
      @Value("${NEXA_AUTH_ISSUER}") String issuer,
      @Value("${NEXA_AUTH_SIGNING_KID}") String kid,
      @Value("${NEXA_AUTH_PRIVATE_KEY_FILE}") String privateKeyFile,
      @Value("${NEXA_AUTH_PUBLIC_KEY_FILE}") String publicKeyFile)
      throws IOException, GeneralSecurityException {
    KeyFactory rsa = KeyFactory.getInstance("RSA");
    var privateKey = (RSAPrivateKey) rsa.generatePrivate(
        new PKCS8EncodedKeySpec(pem(privateKeyFile, "PRIVATE KEY")));
    var publicKey = (RSAPublicKey) rsa.generatePublic(
        new X509EncodedKeySpec(pem(publicKeyFile, "PUBLIC KEY")));
    return new AccessTokens(issuer, kid, privateKey, Map.of(kid, publicKey),
        Clock.systemUTC(), authority);
  }

  private static byte[] pem(String file, String label) throws IOException {
    String contents = Files.readString(Path.of(file)).trim();
    String start = "-----BEGIN " + label + "-----";
    String end = "-----END " + label + "-----";
    if (!contents.startsWith(start) || !contents.endsWith(end)) {
      throw new IllegalArgumentException("Unexpected Auth PEM format");
    }
    return Base64.getDecoder().decode(
        contents.substring(start.length(), contents.length() - end.length()).replaceAll("\\s", ""));
  }
}
