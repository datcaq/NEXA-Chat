package com.nexa.chat.backend.messaging;
import java.time.*;
import java.util.*;
import java.net.URI;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
class TurnLeaseTest {
  @Test void denyUnchargedOrExpiredAndCapToSession() throws Exception {
    var servers=List.of(URI.create("stun:localhost:3478"),URI.create("turns:localhost:5349"));
    var clock=Clock.fixed(Instant.EPOCH,ZoneOffset.UTC);
    var user=UUID.randomUUID();
    var gate=new TurnLease(servers,new byte[32],clock,Duration.ofMinutes(2),(u,s,c)->u.equals(user));
    assertEquals(Instant.ofEpochSecond(90),gate.issue(user,user,user,Instant.ofEpochSecond(600)).expiresAt());
    var end=Instant.ofEpochSecond(50);
    assertThrows(SecurityException.class,()->gate.issue(UUID.randomUUID(),user,user,end));
    assertThrows(SecurityException.class,()->gate.issue(user,user,user,Instant.EPOCH));
    var lease=gate.issue(user,user,user,end);
    assertEquals(end,lease.expiresAt());
    assertFalse(lease.toString().contains(lease.credential()));
    assertNotEquals(lease.credential(),gate.issue(user,user,user,end).credential());
  }
}
