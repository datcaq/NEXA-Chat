package com.nexa.chat.feature.messaging.realtime;

import com.nexa.chat.BuildConfig;
import org.junit.Test;

import static org.junit.Assert.*;

public class MessagingFeaturesTest {
    @Test public void gatesFollowOnlyTheirOwnVariantInput() {
        assertEquals(BuildConfig.STAGE_GROUP, MessagingFeatures.GROUP);
        assertEquals(BuildConfig.STAGE_DIRECT_RETIREMENT, MessagingFeatures.DIRECT_RETIREMENT);
        assertEquals(BuildConfig.STAGE_MEDIA, MessagingFeatures.MEDIA);
        if (!BuildConfig.DEBUG) {
            assertFalse(MessagingFeatures.GROUP || MessagingFeatures.DIRECT_RETIREMENT || MessagingFeatures.MEDIA);
        }
    }
}
