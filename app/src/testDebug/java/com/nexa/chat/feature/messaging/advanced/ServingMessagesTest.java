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
