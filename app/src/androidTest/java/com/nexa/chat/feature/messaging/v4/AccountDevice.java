package com.nexa.chat.feature.messaging.v4;

import com.google.gson.JsonObject;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import okhttp3.*;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

/** Last on a disposable C fixture only. Cancels grace without finalizing. */
public final class AccountDevice {
    public static void run(OkHttpClient anonymous,HttpUrl origin,OkHttpClient http,Scope owner,
                           JsonObject credentials,JsonObject peer,String refresh)throws Exception{
        var current=new AtomicReference<>(owner);
        AccountHttp account=new AccountHttp(origin,anonymous,http,owner,current::get,()->current.set(null));
        String phone=credentials.get("phoneE164").getAsString();
        String password=credentials.get("password").getAsString();
        String unused="+12025550158";
        String invalid=UUID.randomUUID().toString();
        account.requestRecovery(unused.toCharArray());
        account.requestRecovery(phone.toCharArray());
        Package2Device.denied(400,()->account.reset(invalid.toCharArray(),UUID.randomUUID().toString().toCharArray()));
        Package2Device.denied(400,()->account.requestPhone(owner,unused.toCharArray(),invalid.toCharArray()));
        account.requestPhone(owner,unused.toCharArray(),password.toCharArray());
        Package2Device.denied(400,()->account.confirmPhone(owner,unused.toCharArray(),invalid.toCharArray()));
        UUID operation=UUID.randomUUID();
        try{account.deletionIntent(owner,operation,password.toCharArray(),false);fail();}
        catch(IllegalArgumentException required){assertNotNull(current.get());}
        account.deletionIntent(owner,operation,password.toCharArray(),true);
        assertNull(current.get());
        denied(http,new Request.Builder().url(origin.resolve("/api/v1/users/me")).build());
        var json=new JsonObject();
        json.addProperty("refreshToken",refresh);
        denied(anonymous,new Request.Builder().url(origin.resolve("/api/v1/auth/refresh"))
            .post(RequestBody.create(json.toString(),MediaType.get("application/json"))).build());
        Package2Device.denied(400,()->account.cancelDeletion(operation,phone.toCharArray(),invalid.toCharArray()));
        account.cancelDeletion(operation,phone.toCharArray(),password.toCharArray());
        Package2Device.denied(400,()->account.cancelDeletion(operation,phone.toCharArray(),password.toCharArray()));
        denied(http,new Request.Builder().url(origin.resolve("/api/v1/users/me")).build());
    }
    private static void denied(OkHttpClient http,Request request)throws Exception{
        try(Response res=http.newCall(request).execute()){assertEquals(401,res.code());}
    }
}
