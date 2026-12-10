package com.nexa.chat.backend.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexa.chat.backend.groups.GroupCandidateOperations;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class P0CandidateFeatureFlagTest {
  @Test
  void mediaLimitsMayBeReducedButCannotExceedTheR1Ceilings() {
    var limits = DirectMediaR1.uploadLimits(1024, 2048, 4096);
    assertThat(limits.imageBytes()).isEqualTo(1024);
    assertThat(limits.fileBytes()).isEqualTo(2048);
    assertThat(limits.videoBytes()).isEqualTo(4096);
    assertThatThrownBy(() -> DirectMediaR1.uploadLimits(8388609, 2048, 4096))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> DirectMediaR1.uploadLimits(1024, 16777217, 4096))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> DirectMediaR1.uploadLimits(1024, 2048, 33554433))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> DirectMediaR1.uploadLimits(0, 2048, 4096))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private ApplicationContextRunner runner() throws ClassNotFoundException {
    return new ApplicationContextRunner().withUserConfiguration(DirectMediaController.class,
        DirectMediaR1.class, DirectMediaMaintenance.class,
        Class.forName("com.nexa.chat.backend.groups.GroupCandidateConfiguration"));
  }

  @Test
  void mediaAndGroupCandidatesAreAbsentWithoutExplicitFlagsInEveryProfile() throws Exception {
    for (String profile : new String[] {"development", "production", "direct-disposable-test"}) {
      runner().withPropertyValues("spring.profiles.active=" + profile).run(context -> {
        assertThat(context).hasNotFailed().doesNotHaveBean(DirectMediaController.class)
            .doesNotHaveBean(DirectMediaR1.class).doesNotHaveBean(DirectMediaMaintenance.class)
            .doesNotHaveBean(GroupCandidateOperations.class);
      });
    }
  }

  @Test
  void productionProfileDoesNotRegisterDisposableCandidatesEvenWithTheirFlags() throws Exception {
    runner().withPropertyValues("spring.profiles.active=production",
        "nexa.media.direct-candidate.enabled=true", "nexa.media.direct-candidate.cleanup.enabled=true",
        "nexa.auth.postgres-candidate.enabled=true", "nexa.privacy.postgres-candidate.enabled=true",
        "nexa.messaging.direct-rest.enabled=true", "nexa.messaging.group-candidate.enabled=true",
        "nexa.groups.membership-period-candidate.enabled=true").run(context -> {
      assertThat(context).hasNotFailed().doesNotHaveBean(DirectMediaController.class)
          .doesNotHaveBean(DirectMediaR1.class).doesNotHaveBean(DirectMediaMaintenance.class)
          .doesNotHaveBean(GroupCandidateOperations.class);
    });
  }

  @Test
  void cleanupRemainsAbsentWhenOnlyTransferIsEnabled() {
    new ApplicationContextRunner().withUserConfiguration(DirectMediaMaintenance.class)
        .withPropertyValues("spring.profiles.active=direct-disposable-test",
            "nexa.media.direct-candidate.enabled=true").run(context ->
            assertThat(context).hasNotFailed().doesNotHaveBean(DirectMediaMaintenance.class));
  }
}
