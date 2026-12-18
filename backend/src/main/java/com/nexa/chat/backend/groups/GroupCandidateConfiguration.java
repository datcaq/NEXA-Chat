package com.nexa.chat.backend.groups;

import java.time.Clock;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** Candidate-only wiring; no route, production activation or guessed policy defaults. */
@Configuration(proxyBeanMethods = false)
@Profile({"direct-disposable-test","serving-candidate"})
@ConditionalOnProperty(name = {"nexa.messaging.group-candidate.enabled",
    "nexa.groups.membership-period-candidate.enabled"}, havingValue = "true")
class GroupCandidateConfiguration {
  @Bean
  GroupCandidateOperations groupCandidateOperations(JdbcTemplate jdbc,
      PlatformTransactionManager manager, GroupMessageMembershipFence fence,
      @Value("${nexa.messaging.group-candidate.cursor-key}") String encoded,
      @Value("${nexa.messaging.group-candidate.cursor-ttl-seconds}") long ttl,
      @Value("${nexa.messaging.group-candidate.max-body-bytes}") int maxBodyBytes,
      @Value("${nexa.messaging.group-candidate.lock-timeout-ms}") int lockTimeoutMillis) {
    byte[] bytes = Base64.getDecoder().decode(encoded);
    try {
      return new GroupCandidateOperations(jdbc, manager, fence, new SecretKeySpec(bytes, "AES"),
          Clock.systemUTC(), ttl, maxBodyBytes, lockTimeoutMillis);
    } finally { Arrays.fill(bytes, (byte) 0); }
  }
}
