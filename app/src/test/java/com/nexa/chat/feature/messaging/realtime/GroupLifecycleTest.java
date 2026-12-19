package com.nexa.chat.feature.messaging.realtime;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import okhttp3.*;
import okhttp3.mockwebserver.*;
import org.junit.*;
import static org.junit.Assert.*;
import static java.util.UUID.randomUUID;

public class GroupLifecycleTest {
    static final String SHA="8d0c85b6470fe9c4fca244be520ec0c60182f83403a752ea1cfa25ddc5aa7fb4";
    final JsonObject vectors=JsonParser.parseReader(new InputStreamReader(
            getClass().getResourceAsStream("/tv3-group-lifecycle.json"),StandardCharsets.UTF_8)).getAsJsonObject();
    final JsonObject event=vectors.getAsJsonObject("retired");
    final UUID group=GroupChatWire.uuid(event,"conversationId");
    final UUID period=GroupChatWire.uuid(event,"membershipPeriodId");
    final Scope owner=new Scope(randomUUID(),randomUUID(),randomUUID());
    final HttpUrl origin=HttpUrl.get("https://10.0.2.2:36444");
    final MockWebServer server=new MockWebServer();
    final BlockingQueue<Runnable> main=new LinkedBlockingQueue<>();
    final List<UUID> changes=new ArrayList<>();
    final List<GroupLifecycle.Result> results=new ArrayList<>();
    String prefix="/api/v1/groups/"+group;
    boolean current=true;
    GroupLifecycle api;
    GroupAuthorityResolver.Transport transport;

    @Before public void setup() throws Exception {
        server.start();
        var client=new OkHttpClient.Builder().addInterceptor(chain->{
            var request=chain.request();
            return chain.proceed(request.newBuilder().url(server.url(request.url().encodedPath())).build());
        }).build();
        transport=GroupAuthorityResolver.scoped(client);
        api=create(origin,SHA);
    }
    GroupLifecycle create(HttpUrl base,String sha) {
        return new GroupLifecycle(owner,base,group,sha,()->current,transport,main::add,
                (room,p)->{assertEquals(group,room);changes.add(p);});
    }
    @After public void stop() throws Exception { api.close(); server.shutdown(); }

    JsonObject authority(String role) {
        var obj=new JsonObject();
        obj.addProperty("conversationId",group.toString());
        obj.addProperty("accountId",owner.account().toString());
        obj.addProperty("sessionId",owner.sessionId().toString());
        obj.addProperty("membershipPeriodId",period.toString());
        obj.addProperty("membershipGeneration",period.toString());
        obj.addProperty("role",role);
        obj.addProperty("status","ACTIVE");
        obj.addProperty("visibilityRevision","1");
        obj.addProperty("eligibilityEpoch","3");
        obj.addProperty("firstVisibleSequence","42");
        obj.addProperty("historyAvailable",true);
        return obj;
    }
    void respond(int status,JsonObject body) {
        var r=new MockResponse().setResponseCode(status).setHeader("Cache-Control","no-store");
        if(body!=null)r.setBody(body.toString());
        server.enqueue(r);
    }
    RecordedRequest step() throws Exception {
        var run=main.poll(5,TimeUnit.SECONDS);
        assertNotNull(run);
        run.run();
        return server.takeRequest(5,TimeUnit.SECONDS);
    }
    void discover(String role) throws Exception {
        respond(200,authority(role));
        assertTrue(api.discover(results::add));
        assertEquals(prefix+"/membership-authority",step().getPath());
        var result=results.remove(0);
        assertEquals(period,result.period);
        assertEquals(role,result.role);
    }
    @Test public void manifestAndVerifiedSessionRequired() throws Exception {
        assertThrows(IllegalArgumentException.class,()->create(origin,""));
        assertThrows(IllegalArgumentException.class,()->create(HttpUrl.get("https://127.0.0.1:36443"),SHA));
        assertFalse(api.leave(results::add));
        for(String field:List.of("sessionId","accountId","conversationId","membershipGeneration")){
            var obj=authority("OWNER");
            obj.addProperty(field,randomUUID().toString());
            respond(200,obj);
            assertTrue(api.discover(results::add)); step();
            assertEquals(0,results.remove(0).status);
            assertFalse(api.leave(results::add));
        }
    }
    @Test public void roleBoundaryLeaveAndRevoke() throws Exception {
        discover("MEMBER");
        assertFalse(api.currentPeriod(randomUUID(),results::add));
        assertFalse(api.remove(randomUUID(),period,results::add));
        assertFalse(api.transfer(randomUUID(),randomUUID(),period,results::add));
        respond(204,null);
        assertTrue(api.leave(results::add));
        assertFalse(api.leave(results::add));
        var req=step();
        assertEquals("POST",req.getMethod());
        assertEquals(prefix+"/membership-periods/"+period+"/leave",req.getPath());
        assertEquals(204,results.remove(0).status);
        assertEquals(List.of(period),changes);
        assertFalse(api.leave(results::add));
    }
    @Test public void ownerTransferMatchesContractVectorAndDuplicateConflict() throws Exception {
        discover("OWNER");
        var target=vectors.getAsJsonObject("request");
        UUID user=GroupChatWire.uuid(target,"targetUserId");
        var op=randomUUID();
        respond(409,vectors.getAsJsonArray("negative").get(0).getAsJsonObject().getAsJsonObject("error"));
        assertTrue(api.leave(results::add)); step();
        assertEquals("OWNER_TRANSFER_REQUIRED",results.remove(0).code);
        respond(409,vectors.getAsJsonArray("negative").get(3).getAsJsonObject().getAsJsonObject("error"));
        assertTrue(api.transfer(op,user,period,results::add));
        var req=step();
        assertEquals("PUT",req.getMethod());
        assertEquals(prefix+"/ownership/"+op,req.getPath());
        assertEquals(target,JsonParser.parseString(req.getBody().readUtf8()));
        assertEquals("TRANSFER_CONFLICT",results.remove(0).code);
        assertTrue(changes.isEmpty());
        respond(204,null);
        assertTrue(api.transfer(randomUUID(),user,period,results::add)); step();
        assertEquals(List.of(period),changes);
        assertFalse(api.remove(user,period,results::add));
    }
    @Test public void lateRemoveCannotRefreshNewSession() throws Exception {
        discover("OWNER");
        UUID user=randomUUID(),other=randomUUID();
        respond(204,null);
        assertTrue(api.remove(user,other,results::add));
        current=false;
        var req=step();
        assertEquals("DELETE",req.getMethod());
        assertEquals(prefix+"/members/"+user+"/periods/"+other,req.getPath());
        assertTrue(results.isEmpty());
        assertTrue(changes.isEmpty());
    }
    @Test public void exactRetirementVectorAndNoExtraDisclosure() {
        var a=new GroupCandidateWire(group,owner.account(),owner.sessionId(),authority("MEMBER"));
        var generation=GroupChatWire.uuid(event,"connectionGeneration");
        var id=GroupChatWire.uuid(event,"subscriptionId");
        assertTrue(a.retired(event,generation,id));
        for(String key:List.of("connectionGeneration","subscriptionId","conversationId","membershipPeriodId","unknown")){
            var changed=event.deepCopy();
            changed.addProperty(key,randomUUID().toString());
            assertFalse(a.retired(changed,generation,id));
        }
    }
}
