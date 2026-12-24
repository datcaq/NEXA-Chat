package com.nexa.chat.backend.messaging;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AccountMessageHintsTest {
  final UUID recipient=UUID.randomUUID(), sender=UUID.randomUUID(), generation=UUID.randomUUID(),
      room=UUID.randomUUID(), mid=UUID.randomUUID();
  final AccountMessageHints hints=new AccountMessageHints(recipient,generation);
  final AccountMessageHints.Tip tip=new AccountMessageHints.Tip(room,mid,sender,2);
  InboxProjection.Row row(String type,UUID id,long seq,boolean own) {
    return new InboxProjection.Row(room,type,UUID.randomUUID(),1,null,
        new InboxProjection.Preview(id,seq,own,"TEXT","private"),"secret");
  }
  @Test void exactFrame() {
    for(String type:List.of("DIRECT","GROUP"))
      assertEquals(Map.of("type","message.incoming","schemaVersion",1,"connectionGeneration",generation,
          "recipientId",recipient,"senderId",sender,"conversationId",room),hints.hint(tip,row(type,mid,2,false)));
  }
  @Test void noOwnOrHiddenMessage() {
    assertNull(hints.hint(tip,row("DIRECT",mid,2,true)));
    assertNull(hints.hint(new AccountMessageHints.Tip(room,mid,recipient,2),row("GROUP",mid,2,false)));
    assertNull(hints.hint(tip,row("DIRECT",UUID.randomUUID(),1,false)));
    assertNull(hints.hint(tip,row("GROUP",mid,1,false)));
    assertNull(hints.hint(tip,new InboxProjection.Row(room,"GROUP",room,1,null,null,null)));
  }
}
