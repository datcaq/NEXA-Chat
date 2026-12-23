package com.nexa.chat.feature.messaging.advanced;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxWire;
import java.util.*;
import okhttp3.*;
import org.junit.Test;
import static java.util.UUID.randomUUID;
import static org.junit.Assert.*;

public class ServingMessagesTest {
    private final ChatAdmission owner=new ChatAdmission(new Scope(randomUUID(),randomUUID(),randomUUID()),
            Type.GROUP,randomUUID(),randomUUID(),1);
    private boolean active=true;
    private ServingMessages open(boolean enabled) throws Exception {
        var features=new JsonObject();
        features.addProperty("inbox.v1",true);
        for(String key:List.of("canonical-timeline","group-media","location","voice","reply"))
            features.addProperty(key+".v1",enabled);
        var root=new JsonObject();
        root.add("capabilities",features);
        var caps=PremiumInboxWire.capabilities(root.toString());
        return new ServingMessages(new OkHttpClient(),HttpUrl.get("https://127.0.0.1:36444"),owner,caps,()->active);
    }

    @Test public void directHydrationRequiresSameCanonicalMessageAndRealAttachment() {
        var canonical=new JsonObject();
        for(String field:List.of("messageId","conversationId","senderId"))
            canonical.addProperty(field,randomUUID().toString());
        canonical.addProperty("serverSequence","31");
        canonical.addProperty("type","MEDIA");
        canonical.addProperty("createdAt","2026-12-18T17:00:00Z");
        var source=canonical.deepCopy();
        assertFalse(ServingMessages.sameMedia(canonical,source));
        var files=new JsonArray();
        source.add("attachments",files);
        assertFalse(ServingMessages.sameMedia(canonical,source));
        files.add(new JsonObject());
        source.addProperty("createdAt","2026-12-18T17:00:00.000000Z");
        assertTrue(ServingMessages.sameMedia(canonical,source));
        for(String field:List.of("messageId","conversationId","senderId","serverSequence","type")){
            var other=source.deepCopy();
            other.addProperty(field,randomUUID().toString());
            assertFalse(ServingMessages.sameMedia(canonical,other));
        }
        source.addProperty("createdAt","2026-12-18T17:00:00.000001Z");
        assertFalse(ServingMessages.sameMedia(canonical,source));
    }

    @Test public void canonicalPaginationKeepsAuthorityAndReconcilesBothPages() throws Exception {
        var first=randomUUID();
        var second=randomUUID();
        var pages=new java.util.concurrent.atomic.AtomicInteger();
        var client=new OkHttpClient.Builder().addInterceptor(chain->{
            var request=chain.request();
            assertEquals(owner.lineage.toString(),request.header("X-Membership-Period"));
            assertEquals("1",request.header("X-Visibility-Revision"));
            int page=pages.incrementAndGet();
            assertTrue(page<=2);
            assertEquals(page==1?null:"2",request.url().queryParameter("beforeSequence"));
            assertNull(request.url().queryParameter("cursor"));
            JsonObject item=new JsonObject();
            item.addProperty("messageId",page==1?second.toString():first.toString());
            item.addProperty("serverSequence",page==1?"2":"1");
            item.addProperty("createdAt","2026-12-18T17:00:00Z");
            JsonObject body=new JsonObject();
            JsonArray items=new JsonArray();items.add(item);body.add("items",items);
            body.addProperty("nextBeforeSequence",page==1?"2":null);
            return new Response.Builder().request(request).code(200).protocol(Protocol.HTTP_1_1)
                    .message("OK").body(ResponseBody.create(body.toString(),MediaType.get("application/json"))).build();
        }).build();
        var features=new JsonObject();
        features.addProperty("inbox.v1",true);features.addProperty("canonical-timeline.v1",true);
        var root=new JsonObject();root.add("capabilities",features);
        var api=new ServingMessages(client,HttpUrl.get("https://127.0.0.1:36444"),owner,
                PremiumInboxWire.capabilities(root.toString()),()->active);
        assertEquals(2,api.history().size());
        assertEquals(List.of(first,second),api.visibleOrder());
        assertEquals(2,pages.get());
        api.close();
        assertThrows(IllegalStateException.class,api::history);
    }

    @Test public void rejectsDisabledAndMissing() throws Exception {
        assertThrows(IllegalArgumentException.class,()->open(false));
        var caps=PremiumInboxWire.capabilities("{}");
        assertFalse(caps.timeline || caps.voice || caps.location || caps.groupMedia || caps.reply);
    }

    @Test public void consentIsSingleUseAndBoundToPreview() throws Exception {
        var client=open(true);
        var preview=client.preview(0,0);
        assertThrows(IllegalArgumentException.class,()->client.location(randomUUID(),preview,false));
        assertThrows(IllegalArgumentException.class,()->open(true).location(randomUUID(),preview,true));
        assertThrows(IllegalArgumentException.class,()->client.preview(Double.NaN,0));
        assertThrows(IllegalArgumentException.class,()->client.preview(0,-181));
        var request=client.location(randomUUID(),preview,true);
        assertEquals(owner.lineage.toString(),request.header("X-Membership-Period"));
        assertNull(request.header("X-Direct-Authority"));
        assertEquals("1",request.header("X-Visibility-Revision"));
        assertThrows(IllegalArgumentException.class,()->client.location(randomUUID(),preview,true));
    }

    @Test public void settlementCardinalityAndVisibility() throws Exception {
        var client=open(true);
        UUID file=randomUUID();
        assertThrows(IllegalArgumentException.class,()->client.media(randomUUID(),List.of(),null));
        assertThrows(IllegalArgumentException.class,()->client.media(randomUUID(),List.of(file,file),null));
        var files=new ArrayList<UUID>();
        for(int i=0;i<9;i++) files.add(randomUUID());
        assertThrows(IllegalArgumentException.class,()->client.media(randomUUID(),files,null));
        assertNotNull(client.media(randomUUID(),List.of(file),null));
        assertThrows(IllegalArgumentException.class,()->client.reply(randomUUID(),"reply",randomUUID()));
        assertThrows(IllegalArgumentException.class,()->client.detail(randomUUID(),"typed"));
    }

    @Test public void voiceBoundaryAndRetirement() throws Exception {
        var client=open(true);
        var audio=com.nexa.chat.lab.LabTyped.wav(new byte[1920000]);
        assertNotNull(client.stage(randomUUID(),audio,"audio/wav"));
        audio[22]=2;
        assertThrows(IllegalArgumentException.class,()->client.stage(randomUUID(),audio,"audio/wav"));
        assertThrows(IllegalArgumentException.class,()->client.stage(randomUUID(),new byte[1920046],"audio/wav"));
        active=false;
        assertThrows(IllegalStateException.class,()->client.voice(randomUUID()));
        active=true;
        assertThrows(IllegalStateException.class,client::visibleOrder);
    }

    @Test public void foregroundWaveMatchesExistingTransportAndRejectsInvalidLengths() {
        byte[] pcm=new byte[32000];
        assertArrayEquals(com.nexa.chat.lab.LabTyped.wav(pcm),ServingMessages.wave(pcm));
        assertThrows(IllegalArgumentException.class,()->ServingMessages.wave(new byte[1]));
        assertThrows(IllegalArgumentException.class,()->ServingMessages.wave(new byte[1920002]));
    }
}
