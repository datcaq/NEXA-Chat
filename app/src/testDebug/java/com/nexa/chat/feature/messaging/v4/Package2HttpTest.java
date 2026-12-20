package com.nexa.chat.feature.messaging.v4;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.util.UUID;
import java.time.Instant;
import okhttp3.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class Package2HttpTest {
    final UUID me=UUID.randomUUID(), id=UUID.randomUUID();
    final Scope scope=new Scope(me,UUID.randomUUID(),UUID.randomUUID());
    Scope active=scope;
    int status=200;
    boolean switchAccount;
    String expiry="2026-01-08T00:00:00.500Z";
    final Package2Http http=new Package2Http(scope,()->active,HttpUrl.get("https://127.0.0.1:36444"),
        new OkHttpClient.Builder().addInterceptor(chain->{
            if(switchAccount)active=null;
            var response=new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("fixture").code(status).header("Date","Thu, 01 Jan 2026 00:00:00 GMT")
                .header("X-Request-Created-At","2026-01-01T00:00:00.500Z")
                .body(ResponseBody.create("{\"id\":\""+id+"\",\"recipient\":\""+me+"\",\"status\":\"PENDING\"}",MediaType.get("application/json")));
            if(expiry!=null)response.header("X-Request-Expires-At",expiry);
            return response.build();
        }).build());
    @Test public void datePrecision(){
        assertEquals(Instant.parse("2026-01-01T00:00:00.500Z"),http.created(id));
        assertEquals(http.created(id),http.now());
    }
    @Test public void timingRequired(){
        for(String bad:new String[]{null,"bad","2026-01-08T00:00:01Z"}){
            expiry=bad;
            assertThrows(RuntimeException.class,()->http.created(id));
        }
    }
    @Test public void retiredDuringResponse(){
        switchAccount=true;
        assertThrows(IllegalStateException.class,()->http.created(id));
        assertNull(http.requests.unread());
    }
    @Test public void denial(){
        for(int code:new int[]{404,409,429,503,401}){
            status=code;
            assertEquals(code,assertThrows(RequestTransport.Denied.class,()->http.created(id)).status);
        }
        assertThrows(IllegalStateException.class,()->http.created(id));
    }
}
