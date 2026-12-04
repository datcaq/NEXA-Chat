package com.nexa.chat.backend.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class Day8FeatureFlagTest {
  private final ApplicationContextRunner runner = new ApplicationContextRunner()
      .withUserConfiguration(DirectMessagingController.class, DirectRestRuntimeConfiguration.class,
          DirectRealtimeHostConfiguration.class, DirectRealtimeRecipientAdmission.class);

  @Test
  void requiredFlagsAreOffWhenMissingOrFalseInEachProfile() {
    for (String profile : new String[]{"development", "production", "direct-disposable-test"}) {
      var identified = runner.withPropertyValues("spring.profiles.active=" + profile,
          "nexa.privacy.postgres-candidate.enabled=true", "nexa.auth.postgres-candidate.enabled=true");
      identified.run(this::assertClosed);
      identified.withPropertyValues("nexa.messaging.direct-rest.enabled=false",
          "nexa.messaging.realtime.host-candidate-enabled=false").run(this::assertClosed);
    }
  }

  @Test
  void explicitHostOptInRegistersHandshakeWhilePersistentAuthorityIsStillRequired() {
    runner.withPropertyValues("nexa.messaging.realtime.host-candidate-enabled=true",
        "nexa.privacy.postgres-candidate.enabled=false").run(context -> {
      assertThat(context).hasSingleBean(DirectRealtimeHostConfiguration.class);
      assertThat(context).doesNotHaveBean(DirectRealtimeRecipientAdmission.class);
      assertThat(context).doesNotHaveBean(DirectMessagingController.class);
    });
  }

  private void assertClosed(org.springframework.boot.test.context.assertj.AssertableApplicationContext context) {
    assertThat(context).doesNotHaveBean(DirectMessagingController.class)
        .doesNotHaveBean(DirectRestRuntimeConfiguration.class)
        .doesNotHaveBean(DirectRealtimeHostConfiguration.class)
        .doesNotHaveBean(DirectRealtimeRecipientAdmission.class)
        .doesNotHaveBean(DirectRestCursor.Keys.class);
  }
}
