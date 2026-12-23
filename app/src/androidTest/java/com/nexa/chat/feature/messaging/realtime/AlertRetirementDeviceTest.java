package com.nexa.chat.feature.messaging.realtime;

import android.app.NotificationManager;
import android.content.Context;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;
import org.junit.Test;

public class AlertRetirementDeviceTest {
    @Test public void retiredTapAndReplacementLoginCannotReuseRoute() throws Exception {
        Context c=InstrumentationRegistry.getInstrumentation().getTargetContext();
        var manager=c.getSystemService(NotificationManager.class);
        assertTrue(SessionAlerts.enabled(manager,"nexa.messages"));
        var live=new AtomicBoolean(true);
        var account=UUID.randomUUID();
        var id=UUID.randomUUID();
        var key=UUID.randomUUID().toString();
        var client=new okhttp3.OkHttpClient();
        var origin=okhttp3.HttpUrl.get("https://test.invalid");
        var routes=SessionAlerts.class.getDeclaredField("routes");
        routes.setAccessible(true);
        var show=SessionAlerts.class.getDeclaredMethod("show",UUID.class,String.class,String.class,int.class,long.class);
        show.setAccessible(true);
        var owner=new SessionAlerts(c,new Scope(account,UUID.randomUUID(),UUID.randomUUID()),client,origin,live::get);
        try {
            ((Map)routes.get(owner)).put(id,key);
            show.invoke(owner,id,"nexa.messages",key,com.nexa.chat.R.string.alert_new,30000L);
            Thread.sleep(700);
            var posted=java.util.Arrays.stream(manager.getActiveNotifications())
                    .filter(n->("nexa.alert."+id).equals(n.getTag())).findFirst().get();
            assertNotNull(posted.getNotification().contentIntent);
            live.set(false);
            assertNull(owner.consume("nexa.alert."+key));
        } finally { owner.close(); }
        Thread.sleep(500);
        assertTrue(((Map)routes.get(owner)).isEmpty());
        assertFalse(java.util.Arrays.stream(manager.getActiveNotifications())
                .anyMatch(n->("nexa.alert."+id).equals(n.getTag())));
        for(var next:new UUID[]{account,UUID.randomUUID()}){
            try(var replacement=new SessionAlerts(c,new Scope(next,UUID.randomUUID(),UUID.randomUUID()),client,origin,()->true)){
                assertNull(replacement.consume("nexa.alert."+key));
            }
        }
    }
}
