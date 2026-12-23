package com.nexa.chat.backend.groups;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CommittedGroupAckTest {
  @Test void replayOrWrongActorCannotUseCreatedReceiptAndSessionIsMandatory() {
    var db = mock(JdbcTemplate.class);
    var directory = mock(GroupDirectory.class);
    var ack = new CommittedGroupAck(db, directory);
    var actor = UUID.randomUUID();
    var room = UUID.randomUUID();
    var key = UUID.randomUUID();
    var session = UUID.randomUUID();
    var caller = mock(VerifiedCaller.class);
    var member = new GroupCandidateOperations.Membership(room, actor, UUID.randomUUID(), 1, 1L, 1, 0, "MEMBER");
    var message = new GroupCandidateOperations.Message(UUID.randomUUID(), room, actor, "1", Instant.EPOCH, "TEXT", "test");
    var fresh = new GroupCandidateOperations.SendResult(message, true, member);
    var replay = new GroupCandidateOperations.SendResult(message, false, member);
    when(caller.userId()).thenReturn(UUID.randomUUID());
    assertEquals(404, assertThrows(GroupProblem.class, () -> ack.requireCurrentSession(caller, fresh, key)).status);
    when(caller.userId()).thenReturn(actor);
    when(caller.sessionId()).thenReturn(session);
    assertEquals(404, assertThrows(GroupProblem.class, () -> ack.requireCurrentSession(caller, replay, key)).status);
    verifyNoInteractions(db, directory);
    when(db.queryForList(anyString(), eq(UUID.class), eq(room))).thenReturn(List.of(room));
    doThrow(new GroupProblem(401, "UNAUTHENTICATED", "retired")).when(directory).requireExistingUser(actor, session);
    assertEquals(401, assertThrows(GroupProblem.class, () -> ack.requireCurrentSession(caller, fresh, key)).status);
    verify(directory).requireExistingUser(actor, session);
  }
}
