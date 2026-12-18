package com.nexa.chat;

import androidx.appcompat.app.AppCompatDelegate;

public final class NexaApplication extends android.app.Application {
    @Override public void onCreate() {
        super.onCreate();
        AppCompatDelegate.setDefaultNightMode(getSharedPreferences("appearance", MODE_PRIVATE)
                .getInt("mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM));
    }
}
