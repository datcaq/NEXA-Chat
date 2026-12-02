package com.nexa.chat.backend.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class DirectRestRegistrationTest {
  @Test
  void enablingCandidateWithoutOperationsFailsClosedAtStartup() {
    new ApplicationContextRunner()
        .withUserConfiguration(DirectMessagingController.class)
        .withPropertyValues("nexa.messaging.direct-rest.enabled=true")
        .run(context -> {
          assertThat(context).hasFailed();
          assertThat(context.getStartupFailure())
              .hasRootCauseInstanceOf(NoSuchBeanDefinitionException.class)
              .hasStackTraceContaining(DirectMessagingController.Operations.class.getName());
        });
  }
}
