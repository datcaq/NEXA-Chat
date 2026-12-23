package com.nexa.chat.feature.messaging.realtime;

import com.nexa.chat.BuildConfig;

/** Debug candidate selection only. Admission still requires current authority. */
final class MessagingFeatures {
    static final boolean GROUP = BuildConfig.DEBUG && BuildConfig.STAGE_GROUP;
    static final boolean DIRECT_RETIREMENT = BuildConfig.DEBUG && BuildConfig.STAGE_DIRECT_RETIREMENT;
    static final boolean MEDIA = BuildConfig.DEBUG && BuildConfig.STAGE_MEDIA;
    private MessagingFeatures() {}
}
