package com.nexa.chat.feature.calling;

import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.util.UUID;
import okhttp3.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class GroupSfuHttpTest {
    private final ChatAdmission owner=new ChatAdmission(new Scope(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID()),
            Type.GROUP,UUID.randomUUID(),UUID.randomUUID(),4);
    private ChatAdmission current=owner;
    private final UUID id=UUID.randomUUID();
    private final OkHttpClient client=new OkHttpClient.Builder().addInterceptor(chain->{
        Request req=chain.request();
        assertEquals(owner.lineage.toString(),req.header("X-Membership-Period"));
        assertEquals("4",req.header("X-Visibility-Revision"));
        current=null;
        return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
            .body(ResponseBody.create("{\"callId\":\""+id+"\",\"state\":\"ACCEPTED\",\"revision\":2}",MediaType.get("application/json"))).build();
    }).build();
    @Test public void sessionSwitch(){
        var port=new GroupSfuHttp(owner,()->current,HttpUrl.get("https://127.0.0.1:36444"),client);
        assertThrows(IllegalStateException.class,()->port.mutate(GroupSfuHttp.Action.JOIN,GroupSfuHttp.Mode.VOICE,UUID.randomUUID(),id));
    }
    @Test public void restrictOrigins(){
        assertThrows(IllegalArgumentException.class,()->new GroupSfuHttp(owner,()->owner,HttpUrl.get("https://example.org"),client));
    }
}
