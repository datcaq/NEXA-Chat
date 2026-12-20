package com.nexa.chat.backend.messaging;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class PublicPremiumBoundaryTest {
  @Test void unsupportedPublicActivationsFailClosed() {
    for (String key : List.of("read-receipt", "premium-wss", "reply", "reaction",
        "group-media", "voice", "location", "canonical-timeline")) {
      var env = new MockEnvironment().withProperty("nexa.premium." + key + ".enabled", "true");
      assertThrows(IllegalStateException.class, () -> InboxCandidateController.capabilities(env), key);
    }
  }

  @Test void accidentalMixedProfilesCannotRegisterTrialOrLab() {
    for (String profile : List.of("serving-candidate", "production", "prod", "isolated")) {
      try (var ctx = new AnnotationConfigApplicationContext()) {
        var env = new MockEnvironment().withProperty("nexa.premium.lab.enabled", "true")
            .withProperty("nexa.premium.lab.wire-trial", "true");
        env.setActiveProfiles("direct-disposable-test", profile);
        ctx.setEnvironment(env);
        ctx.register(PremiumTrialAdapter.class, PremiumLab.class, LabSchedule.class);
        for (var type : List.of(PremiumTrialAdapter.class, PremiumLab.class, LabSchedule.class))
          assertEquals(profile.equals("isolated") ? 1 : 0,
              ctx.getBeanFactory().getBeanNamesForType(type).length, profile + " " + type);
      }
    }
  }
  @Test void directGenerationStartsAtCommittedTailAndNeverRewinds() {
    var cursor=new DirectWebSocketGateway.DirectCursor(8);
    assertEquals(8,cursor.after());
    cursor.advance(10);
    assertThrows(IllegalStateException.class,()->cursor.advance(10));
    assertThrows(IllegalStateException.class,()->cursor.advance(9));
    assertEquals(10,cursor.after());
  }
}
