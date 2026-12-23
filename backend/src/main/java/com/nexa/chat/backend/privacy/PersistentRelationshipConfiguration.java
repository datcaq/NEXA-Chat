package com.nexa.chat.backend.privacy;

import com.nexa.chat.backend.groups.GroupDirectory;
import com.nexa.chat.backend.security.TransactionSessionFence;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** Composes the persistent candidate on the host transaction manager. It registers no transport. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "nexa.privacy.postgres-candidate.enabled", havingValue = "true")
public class PersistentRelationshipConfiguration {
  @Bean
  @Primary
  @ConditionalOnProperty(name = "nexa.groups.postgres-directory-candidate.enabled", havingValue = "true")
  GroupDirectory postgresGroupDirectory(JdbcTemplate jdbc, TransactionSessionFence sessions,
      FencedRelationshipAuthority authority, PostgresRelationshipReader reader,
      @Value("${nexa.groups.relationship-invitations-candidate.enabled:false}") boolean invitationsEnabled) {
    return new PostgresGroupDirectory(jdbc, sessions, authority, reader, invitationsEnabled);
  }

  @Bean
  PostgresRelationshipReader postgresRelationshipReader(JdbcTemplate jdbc,
      org.springframework.beans.factory.ObjectProvider<MessageRequestPolicy> requests) {
    return new PostgresRelationshipReader(jdbc,requests.getIfAvailable()!=null);
  }

  @Bean
  FencedRelationshipAuthority relationshipAuthority(JdbcTemplate jdbc, TransactionSessionFence sessions,
                                                PostgresRelationshipReader reader) {
    return new FencedRelationshipAuthority(jdbc.getDataSource(), sessions, reader);
  }

  @Bean
  PostgresRelationshipWriter postgresRelationshipWriter(
      JdbcTemplate jdbc, PlatformTransactionManager manager, TransactionSessionFence sessions, PostgresRelationshipReader reader) {
    return new PostgresRelationshipWriter(jdbc, manager, sessions, reader);
  }

  @Bean
  PostgresHistoryVisibility postgresHistoryVisibility(
      JdbcTemplate jdbc, PlatformTransactionManager manager, TransactionSessionFence sessions) {
    return new PostgresHistoryVisibility(jdbc, manager, sessions);
  }

  @Bean
  AtomicOriginalDisclosure atomicOriginalDisclosure(
      JdbcTemplate jdbc, PlatformTransactionManager manager, TransactionSessionFence sessions) {
    return new AtomicOriginalDisclosure(jdbc, manager, sessions);
  }

  @Bean
  PostgresDirectAdmission postgresDirectAdmission(
      JdbcTemplate jdbc, PlatformTransactionManager manager, TransactionSessionFence sessions) {
    return new PostgresDirectAdmission(jdbc, manager, sessions);
  }
}
