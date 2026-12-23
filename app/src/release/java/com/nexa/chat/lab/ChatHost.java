package com.nexa.chat.lab;

import androidx.appcompat.app.AppCompatActivity;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.messaging.inbox.ReadCursorClient;

public final class ChatHost {
    private ChatHost() {}
    public static ReadCursorClient attach(AppCompatActivity host, ForegroundAuthSession auth,
            ReadCursorClient reader) { return reader; }
}
