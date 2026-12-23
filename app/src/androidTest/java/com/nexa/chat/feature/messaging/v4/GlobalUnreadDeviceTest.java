package com.nexa.chat.feature.messaging.v4;

import android.os.Handler;
import android.os.Looper;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.feature.messaging.inbox.GlobalUnread;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxWire;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import okhttp3.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class GlobalUnreadDeviceTest {
    @Test public void mainThreadProjectionClearsOnAccountReplacement() throws Exception {
        var owner = new Scope(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID());
        var current = new AtomicReference<>(owner);
        var main = new Handler(Looper.getMainLooper());
        var app = InstrumentationRegistry.getInstrumentation();
        var value = new AtomicReference<Long>();
        var received = new CountDownLatch(1);
        var http = new OkHttpClient.Builder().addInterceptor(chain -> new Response.Builder()
                .request(chain.request()).code(200).message("fixture").protocol(Protocol.HTTP_1_1)
                .body(ResponseBody.create("{\"unreadCount\":2147483648}",MediaType.get("application/json")))
                .build()).build();
        var capabilities = PremiumInboxWire.capabilities(
                "{\"capabilities\":{\"inbox.v1\":true,\"global-unread.v1\":true}}");
        var badge = new GlobalUnread(http,HttpUrl.get("https://example.invalid"),owner,current::get,main::post);
        app.runOnMainSync(() -> {
            badge.observe(count -> {
                assertSame(Looper.getMainLooper(),Looper.myLooper());
                value.set(count);
                if (count!=null) received.countDown();
            });
            badge.bind(capabilities);
        });
        assertTrue(received.await(10,TimeUnit.SECONDS));
        assertEquals(Long.valueOf(2147483648L),value.get());
        app.runOnMainSync(() -> {
            current.set(null);
            assertNull(badge.value());
            assertNull(value.get());
            badge.close();
        });
    }
}
