package com.nexa.chat.feature.auth.session;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;

/** Instrumentation-only bridge to the same authenticated origin fence as the app. */
public final class GroupTestSession {
    private GroupTestSession() {}
    public static OkHttpClient bind(OkHttpClient template,HttpUrl origin,String bearer) {
        return ScopedAuthInterceptor.bind(template,origin,()->bearer);
    }
}
