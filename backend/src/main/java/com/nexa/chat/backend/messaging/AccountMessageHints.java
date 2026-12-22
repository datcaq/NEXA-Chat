package com.nexa.chat.backend.messaging;

import java.io.IOException;
import java.util.*;
import org.springframework.security.core.Authentication;

/** One cursor per authenticated socket. The scanner sees only committed rows.
 * A hint coalesces changes; reconnect and message display use authenticated Inbox.
 */
final class AccountMessageHints {
  record Tip(UUID conversation, UUID message, UUID sender, long sequence) {}
  interface Sink { void send(Map<String,Object> frame) throws IOException; }
  private final UUID recipient, generation;
  private Map<UUID,Tip> previous;

  AccountMessageHints(UUID recipient, UUID generation) {
    this.recipient = recipient;
    this.generation = generation;
  }

  private Map<UUID,Tip> tips(InboxHost host) {
    var result = new HashMap<UUID,Tip>();
    host.storage().query("""
        select c.id, m.id, m.sender_id, m.server_sequence
        from conversation_members cm join conversations c on c.id=cm.conversation_id
        cross join lateral (
          (select id,sender_id,server_sequence from direct_text_messages
           where conversation_id=c.id and c.type='DIRECT' order by server_sequence desc limit 1)
          union all
          (select id,sender_id,server_sequence from group_candidate_text_messages
           where conversation_id=c.id and c.type='GROUP' order by server_sequence desc limit 1)
        ) m
        where cm.user_id=? and cm.status='ACTIVE'
        """, rs -> {
          UUID room = rs.getObject(1,UUID.class);
          result.put(room,new Tip(room,rs.getObject(2,UUID.class),rs.getObject(3,UUID.class),rs.getLong(4)));
        }, recipient);
    return result;
  }

  void seed(InboxHost host) { previous = tips(host); }

  Map<String,Object> hint(Tip tip, InboxProjection.Row row) {
    var last = row.last();
    if (tip == null || last == null || last.own() || recipient.equals(tip.sender())
        || !tip.conversation().equals(row.conversation()) || !last.id().equals(tip.message())
        || last.sequence()!=tip.sequence()) return null;
    return Map.of("type","message.incoming","schemaVersion",1,"connectionGeneration",generation,
        "recipientId",recipient,"senderId",tip.sender(),"conversationId",tip.conversation());
  }

  void poll(InboxHost host, Authentication auth, Sink sink) {
    var next = tips(host);
    var changed = new HashMap<UUID,Tip>();
    next.forEach((room,tip) -> {
      if (!recipient.equals(tip.sender()) && !tip.equals(previous.get(room))) changed.put(room,tip);
    });
    if (!changed.isEmpty()) host.admitted(auth,InboxPages.Filter.ALL,(actor,scopes) -> {
      if (!recipient.equals(actor.userId())) throw new IllegalStateException();
      var selected = scopes.stream().filter(s -> changed.containsKey(s.conversation())).toList();
      for (var row : new InboxProjection(host.storage(),true).load(actor,selected)) {
        var frame = hint(changed.get(row.conversation()),row);
        if (frame != null) {
          try { sink.send(frame); }
          catch (IOException ex) { throw new java.io.UncheckedIOException(ex); }
        }
      }
      return null;
    });
    previous = next;
  }
}
