package com.nexa.chat;

import androidx.appcompat.app.AppCompatDelegate;

public final class NexaApplication extends android.app.Application {
    @Override public void onCreate() {
        super.onCreate();
        com.nexa.chat.feature.messaging.realtime.SessionAlerts.setup(this);
        AppCompatDelegate.setDefaultNightMode(getSharedPreferences("appearance", MODE_PRIVATE)
                .getInt("mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM));
    }
}
