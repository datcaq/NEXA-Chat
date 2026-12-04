package com.nexa.chat.backend.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class DirectRestRegistrationTest {
  @Test
  void directWebSocketRequiresItsOwnExplicitEnablement() {
    new ApplicationContextRunner()
        .withUserConfiguration(DirectWebSocketGateway.class)
        .withPropertyValues("nexa.messaging.direct-rest.enabled=true",
            "nexa.auth.postgres-candidate.enabled=true", "nexa.privacy.postgres-candidate.enabled=true")
        .run(context -> assertThat(context).doesNotHaveBean(DirectWebSocketGateway.class));
  }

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
