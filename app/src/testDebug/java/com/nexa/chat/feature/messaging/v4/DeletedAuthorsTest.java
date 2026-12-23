package com.nexa.chat.feature.messaging.v4;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.util.*;
import static java.util.UUID.randomUUID;
import static org.junit.Assert.*;
import org.junit.Test;
public class DeletedAuthorsTest {
    final Object page=new Object();
    final UUID id=randomUUID();
    ChatAdmission fresh(){return new ChatAdmission(new Scope(randomUUID(),randomUUID(),randomUUID()),Type.GROUP,randomUUID(),randomUUID(),1);}
    final ChatAdmission owner=fresh();
    DeletedAuthors parse(String text){
        return new DeletedAuthors(owner,page,Collections.singleton(id),new okhttp3.Headers.Builder().add("X-Deleted-Author-Messages",text).build());
    }
    @Test public void pageOnly(){
        var marks=parse(id.toString());
        assertTrue(marks.marked(owner,page,id));
        assertFalse(marks.marked(owner,new Object(),id));
        assertFalse(marks.marked(fresh(),page,id));
        assertFalse(parse("").marked(owner,page,id));
    }
    @Test public void invalid(){
        for(String value:new String[]{"bad",id+",",id+","+id,randomUUID().toString()})
            assertThrows(IllegalArgumentException.class,()->parse(value));
    }
}
