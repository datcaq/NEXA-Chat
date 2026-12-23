package com.nexa.chat.feature.messaging.v4;

import com.google.gson.JsonParser;
import com.nexa.chat.feature.messaging.inbox.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.*;
import okhttp3.mockwebserver.*;
import org.junit.*;
import static java.util.UUID.randomUUID;
import static org.junit.Assert.*;

public class UnifiedTransportTest {
    final Scope owner = new Scope(randomUUID(),randomUUID(),randomUUID());
    Scope live = owner;
    final UUID id = randomUUID(), grant = randomUUID();
    final Summary row = new Summary(id,Type.DIRECT,null,null,Instant.EPOCH,"1","2",grant,null,null,5,"9");
    final PremiumInboxState inbox = new PremiumInboxState(owner);
    final MockWebServer server = new MockWebServer();
    final BlockingQueue<Runnable> main = new LinkedBlockingQueue<>();
    final List<Integer> errors = new ArrayList<>();
    PremiumInboxWire.Capabilities caps;
    V4Http http;
    PreferenceSource source;
    MessagingContractAdapter adapter;
    WorkSyncAdapter sync;
    WorkClassification work;
    SessionManagement sessions;
    int refresh, retired;
    OkHttpClient client;

    @Before public void start() throws Exception {
        server.start();
        caps = PremiumInboxWire.capabilities("{\"capabilities\":{\"inbox.v1\":true,\"chat-archive.v1\":true,"
                +"\"work-classification.v1\":true,\"session-management.v1\":true}}");
        inbox.snapshot(owner,"888",List.of(row));
        client = new OkHttpClient.Builder().addInterceptor(chain -> {
            var req=chain.request();
            return chain.proceed(req.newBuilder().url(server.url(req.url().encodedPath()
                    +(req.url().encodedQuery()==null?"":"?"+req.url().encodedQuery()))).build());
        }).build();
        http = new V4Http(owner,()->live,client,HttpUrl.get("https://example.invalid"),main::add,()->retired++);
        source = new PreferenceSource(http,inbox,()->caps,()->refresh++,errors::add);
        adapter = new MessagingContractAdapter(owner,()->live,source);
        work = new WorkClassification(owner,()->live);
        sync = new WorkSyncAdapter(owner,()->live,work,source,()->{});
        sessions = new SessionManagement(http,()->caps,()->retired++,errors::add);
    }
    @After public void stop() throws Exception {
        sessions.close(); sync.close(); adapter.close(); source.close(); server.shutdown();
    }
    void reply(String body) { server.enqueue(new MockResponse().setBody(body)); }
    void step() throws Exception {
        Runnable action = main.poll(5,TimeUnit.SECONDS);
        assertNotNull(action);
        action.run();
    }
    RecordedRequest take() throws Exception {
        var req=server.takeRequest(5,TimeUnit.SECONDS);
        assertNotNull(req);
        return req;
    }
    String snapshot(long rev,boolean selected) {
        return "{\"revision\":"+rev+",\"conversations\":["+(selected?"\""+id+"\"":"")+"]}";
    }
    String result(String field,long rev) {
        return "{\"conversationId\":\""+id+"\",\"revision\":"+rev+",\""+field+"\":true}";
    }
    @Test public void authorizedArchiveCannotDispatchMessageRequests() throws Exception {
        reply(snapshot(1,false));
        assertTrue(adapter.connect());
        step();
        assertEquals("/api/v1/users/me/archive", take().getPath());
        var repo = adapter.repository();
        assertTrue(repo.snapshotReady());
        assertNull(repo.unreadRequests());
        assertFalse(repo.request(randomUUID()));
        assertFalse(repo.decide(randomUUID(), true));
        assertFalse(repo.decide(randomUUID(), false));
        for (var action : List.of(MessagingContract.Action.REQUEST, MessagingContract.Action.ACCEPT,
                MessagingContract.Action.REJECT)) {
            assertFalse(source.submit(new MessagingContract.Command(owner, randomUUID(), action, 1L, null)));
        }
        assertNull(server.takeRequest(250, TimeUnit.MILLISECONDS));
        assertEquals(1, server.getRequestCount());
    }
    @Test public void gatesAreIndependentAndAbsentMeansOff() throws Exception {
        caps = PremiumInboxWire.capabilities("{\"capabilities\":{\"inbox.v1\":true}}");
        adapter.connect(); sync.bind(inbox);
        assertFalse(sessions.list(x->fail()));
        assertFalse(adapter.repository().archive(inbox,row,true));
        assertFalse(sync.set(row,true));
        assertEquals(0,server.getRequestCount());
        caps = PremiumInboxWire.capabilities("{\"capabilities\":{\"inbox.v1\":true,\"work-classification.v1\":true}}");
        reply(snapshot(0,false)); sync.bind(inbox); step();
        assertFalse(source.archiveEnabled());
        assertTrue(work.available());
        assertFalse(sessions.list(x->fail()));
    }
    @Test public void archiveLongRevisionReplayAndBadge() throws Exception {
        long revision = Long.MAX_VALUE-1;
        reply(snapshot(revision,false)); adapter.connect(); step();
        assertEquals("/api/v1/users/me/archive",take().getPath());
        var repo=adapter.repository();
        assertEquals(Long.valueOf(5),repo.visibleUnreadSubtotal(inbox));
        server.enqueue(new MockResponse().setResponseCode(503));
        reply(result("archived",Long.MAX_VALUE));
        assertTrue(repo.archive(inbox,row,true)); step(); step();
        var first=take();
        assertEquals("PUT",first.getMethod());
        assertEquals("/api/v1/users/me/archive/"+id,first.getPath());
        String body=first.getBody().readUtf8();
        assertEquals(body,take().getBody().readUtf8());
        var json=JsonParser.parseString(body).getAsJsonObject();
        assertEquals(4,json.size());
        assertEquals(revision,json.get("expectedRevision").getAsLong());
        assertEquals(grant.toString(),json.get("authorityId").getAsString());
        assertTrue(json.get("archived").getAsBoolean());
        assertNotNull(UUID.fromString(json.get("operationId").getAsString()));
        assertEquals(1,refresh);
        assertTrue(errors.isEmpty());
        reply(snapshot(Long.MAX_VALUE,true)); adapter.connect(); step();
        assertEquals(Long.valueOf(0),repo.visibleUnreadSubtotal(inbox));
        assertEquals(Integer.valueOf(5),row.unreadCount());
        assertEquals("9",row.readThrough());
    }
    @Test public void archiveRejectsWrongIdentityFlagRevisionAndShape() throws Exception {
        String ok=result("archived",3);
        for(String bad:List.of(ok.replace(id.toString(),randomUUID().toString()),ok.replace("true","false"),
                result("archived",5),result("archived",-1),ok.replace(":3",":\"3\""),ok.replace("}",",\"extra\":0}"))) {
            reply(snapshot(2,false)); adapter.connect(); step(); reply(bad);
            assertTrue(adapter.repository().archive(inbox,row,true)); step();
            assertEquals(Integer.valueOf(-1),errors.remove(0));
        }
    }
    @Test public void workAndArchiveConflictRequireRefetch() throws Exception {
        reply(snapshot(4,false)); adapter.connect(); step(); take();
        reply(snapshot(19,true)); sync.bind(inbox); step(); take();
        assertEquals(Long.valueOf(5),adapter.repository().visibleUnreadSubtotal(inbox));
        server.enqueue(new MockResponse().setResponseCode(409));
        assertTrue(sync.set(row,false)); step();
        var req=take();
        assertEquals("/api/v1/users/me/work-classification/"+id,req.getPath());
        var json=JsonParser.parseString(req.getBody().readUtf8()).getAsJsonObject();
        assertEquals(19,json.get("expectedRevision").getAsLong());
        assertFalse(json.get("work").getAsBoolean());
        assertFalse(sync.set(row,false));
        assertEquals(1,refresh);
        reply(snapshot(5,false)); adapter.connect(); step();
        server.enqueue(new MockResponse().setResponseCode(409));
        assertTrue(adapter.repository().archive(inbox,row,true)); step();
        assertEquals(List.of(409,409),errors);
        assertFalse(adapter.repository().archive(inbox,row,true));
        reply(snapshot(6,true)); adapter.connect(); step();
        assertEquals(Long.valueOf(0),adapter.repository().visibleUnreadSubtotal(inbox));
    }
    @Test public void lateSnapshotCannotCrossGrantAccountOrReconnect() throws Exception {
        reply(snapshot(4,true)); adapter.connect();
        var old=main.poll(5,TimeUnit.SECONDS);
        assertNotNull(old);
        reply(snapshot(5,false)); adapter.connect(); step(); old.run();
        assertEquals(Long.valueOf(5),adapter.repository().visibleUnreadSubtotal(inbox));
        reply(snapshot(5,true)); sync.bind(inbox);
        inbox.snapshot(owner,"888",List.of(new Summary(id,Type.DIRECT,null,null,Instant.EPOCH,
                "1","2",randomUUID(),null,null,5,"9")));
        step(); assertFalse(work.available());
        live=new Scope(randomUUID(),randomUUID(),randomUUID());
        assertNull(adapter.repository().visibleUnreadSubtotal(inbox));
        assertFalse(sessions.list(x->fail()));
    }
    @Test public void unchangedPreferenceRevisionsRebindToCurrentAuthorityOnly() throws Exception {
        reply(snapshot(7,true)); adapter.connect(); step();
        reply(snapshot(11,true)); sync.bind(inbox); step();
        assertTrue(work.contains(inbox,row));
        assertEquals(Long.valueOf(0),adapter.repository().visibleUnreadSubtotal(inbox));
        adapter.disconnect(); sync.invalidate();
        Summary newRow=new Summary(id,Type.DIRECT,null,null,Instant.EPOCH,
                "2","3",randomUUID(),null,null,7,"9");
        inbox.snapshot(owner,"999",List.of(newRow));
        reply(snapshot(7,false)); adapter.connect(); step();
        reply(snapshot(11,false)); sync.bind(inbox); step();
        assertFalse(work.contains(inbox,newRow));
        assertEquals(Long.valueOf(7),adapter.repository().visibleUnreadSubtotal(inbox));
        assertFalse(adapter.repository().archive(inbox,row,true));
        assertFalse(sync.set(row,true));
    }
    @Test public void unknownNonArchivedBadgeNeverBecomesZero() throws Exception {
        var unknown=new Summary(randomUUID(),Type.GROUP,null,null,Instant.EPOCH,
                "1","1",null,randomUUID(),null,null,null);
        inbox.snapshot(owner,"14",List.of(row,unknown));
        reply(snapshot(2,true)); adapter.connect(); step();
        assertNull(adapter.repository().visibleUnreadSubtotal(inbox));
        reply(snapshot(3,true).replace(id.toString(),unknown.conversationId().toString()));
        adapter.connect(); step();
        assertEquals(Long.valueOf(5),adapter.repository().visibleUnreadSubtotal(inbox));
        assertNull(unknown.unreadCount());
    }
    @Test public void mutationCompletionIsFencedAfterSwitch() throws Exception {
        reply(snapshot(1,false)); adapter.connect(); step();
        reply(result("archived",2)); assertTrue(adapter.repository().archive(inbox,row,true));
        var queued=main.poll(5,TimeUnit.SECONDS);
        assertNotNull(queued);
        live=new Scope(owner.account(),randomUUID(),randomUUID());
        queued.run();
        assertEquals(0,refresh);
        assertNull(adapter.repository().visibleUnreadSubtotal(inbox));
    }
    @Test public void deleteRequires204AndCurrentInventory() throws Exception {
        String list="{\"items\":["+item(owner.sessionId(),true)+"]}";
        var rows=new ArrayList<SessionManagement.Item>();
        reply(list); sessions.list(rows::addAll); step();
        reply("{}"); assertTrue(sessions.delete(rows.get(0),()->fail())); step();
        assertEquals(List.of(200),errors);
        assertEquals(0,retired);
        assertFalse(sessions.delete(rows.get(0),()->fail()));
        reply(list); sessions.list(rows::addAll);
        live=null; step();
        assertEquals(1,rows.size());
    }
    String item(UUID id,boolean current) {
        return "{\"id\":\""+id+"\",\"current\":"+current+",\"createdAt\":\"2026-12-19T00:00:00Z\",\"state\":\"ACTIVE\"}";
    }
    @Test public void onlyDeleteLatestAuthorizedSelectionAndRetireSelf() throws Exception {
        UUID other=randomUUID();
        String list="{\"items\":["+item(owner.sessionId(),true)+","+item(other,false)+"]}";
        var seen=new ArrayList<SessionManagement.Item>();
        reply(list); sessions.list(seen::addAll); step();
        assertEquals("/api/v1/users/me/sessions",take().getPath());
        server.enqueue(new MockResponse().setResponseCode(204));
        assertTrue(sessions.delete(seen.get(1),()->refresh++)); step();
        var req=take();
        assertEquals("DELETE",req.getMethod());
        assertEquals("/api/v1/users/me/sessions/"+other,req.getPath());
        assertEquals(0,req.getBodySize());
        assertEquals(1,refresh);
        assertEquals(0,retired);
        assertFalse(sessions.delete(seen.get(0),()->fail()));
        reply(list); sessions.list(seen::addAll); step();
        server.enqueue(new MockResponse().setResponseCode(204));
        assertTrue(sessions.delete(seen.get(2),()->fail())); step();
        assertEquals(1,retired);
        assertFalse(sessions.list(x->fail()));
    }
    @Test public void inventoryRejectsUnownedOrMalformedAndRevokedSession() throws Exception {
        String good=item(owner.sessionId(),true);
        for(String bad:List.of(item(randomUUID(),true),good+","+good,good.replace("ACTIVE","RETIRED"),
                good.replace("true","1"),good.replace("}",",\"unexpected\":null}"))){
            reply("{\"items\":["+bad+"]}"); sessions.list(x->fail()); step();
            assertEquals(Integer.valueOf(-1),errors.remove(0));
        }
        server.enqueue(new MockResponse().setResponseCode(401));
        sessions.list(x->fail()); step();
        assertEquals(1,retired);
        assertFalse(sessions.list(x->fail()));
    }
}
