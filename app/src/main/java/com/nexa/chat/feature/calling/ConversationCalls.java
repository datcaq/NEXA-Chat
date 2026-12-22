package com.nexa.chat.feature.calling;

import android.content.Context;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;

/** One foreground room, one authenticated messaging socket. All callbacks run on its owner. */
public interface ConversationCalls extends CallController.Factory {
    void attach(Context application, CallController controller);
    void connected(ChatAdmission chat, UUID generation, UUID subscription, OkHttpClient http,
                   HttpUrl origin, BooleanSupplier current, Predicate<String> send, LongSupplier serverTimeUpperBound);
    void frame(String raw);
    void disconnected(boolean recoverable);
}
