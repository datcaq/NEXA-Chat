package com.nexa.chat.backend.auth;

import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration
@Profile("serving-candidate & !production & !prod")
@ConditionalOnProperty(name={"nexa.package2.accounts.enabled","nexa.package2.isolated","nexa.premium.serving.enabled"},havingValue="true")
class PrivateAccountLab {
  @Bean
  PrivateDispatch disposableMailbox(JdbcTemplate db,PlatformTransactionManager tx,
      @org.springframework.beans.factory.annotation.Value("${nexa.package2.accounts.key}") String path) throws Exception {
    return new PrivateDispatch(db,new TransactionTemplate(tx),Files.readAllBytes(Path.of(path)));
  }

  // A disabled account cannot use its retired bearer. Each route validates a separate proof.
  @Bean @Order(0)
  SecurityFilterChain challengeProofs(HttpSecurity http) throws Exception {
    var paths=PathPatternRequestMatcher.withDefaults();
    return http.securityMatcher(new OrRequestMatcher(
            paths.matcher(HttpMethod.POST,"/api/v1/auth/recovery/request"),
            paths.matcher(HttpMethod.POST,"/api/v1/auth/recovery/reset"),
            paths.matcher(HttpMethod.POST,"/api/v1/auth/deletion/cancel")))
        .csrf(csrf->csrf.disable())
        .sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(a->a.anyRequest().permitAll()).build();
  }
}
