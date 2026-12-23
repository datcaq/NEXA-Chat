package com.nexa.chat.backend.messaging;

import com.nexa.chat.backend.messaging.DirectMessagingService.Authority;
import com.nexa.chat.backend.security.TransactionSessionFence;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "nexa.auth.postgres-candidate.enabled", havingValue = "true")
class CombinedDirectConfiguration {
  @Bean
  CombinedDirectBackend combinedDirectBackend(
      JdbcTemplate jdbc, PlatformTransactionManager transactions, TransactionSessionFence sessions,
      ObjectProvider<Authority> relationshipAuthority) {
    return new CombinedDirectBackend(jdbc, transactions, sessions, relationshipAuthority::getIfUnique);
  }
}
