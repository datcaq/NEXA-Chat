package com.nexa.chat.backend.groups;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Package 2 REST only. This check never authorizes delivery, history or replay. */
@Component
@Profile("serving-candidate & !production & !prod")
@ConditionalOnProperty(name = {"nexa.premium.serving.enabled", "nexa.package2.isolated",
    "nexa.package2.groups.enabled"}, havingValue = "true")
class CommittedGroupAck {
  private final JdbcTemplate db;
  private final GroupDirectory directory;

  CommittedGroupAck(JdbcTemplate db, GroupDirectory directory) {
    this.db = db;
    this.directory = directory;
  }

  @Transactional
  public void requireCurrentSession(VerifiedCaller caller, GroupCandidateOperations.SendResult result,
                                    UUID clientMessageId) {
    var message = result.message();
    var membership = result.membership();
    if (!result.created() || !caller.userId().equals(message.senderUserId())
        || !caller.userId().equals(membership.actorId())
        || !message.conversationId().equals(membership.conversationId())) throw hidden();
    try {
      // Same conversation -> session order as lifecycle writers. The operation
      // was authorized inside sendAtomic and is already durable at this point.
      if (db.queryForList("select id from conversations where id=? and type='GROUP' for update",
          UUID.class, message.conversationId()).isEmpty()) throw hidden();
      directory.requireExistingUser(caller.userId(), caller.sessionId());
      if (!Boolean.TRUE.equals(db.queryForObject("""
          select exists(select 1 from group_candidate_text_messages
            where id=? and conversation_id=? and sender_id=? and sender_period_id=?
              and client_message_id=? and server_sequence=?)
          """, Boolean.class, message.messageId(), message.conversationId(), caller.userId(),
          membership.periodId(), clientMessageId, Long.parseLong(message.serverSequence())))) throw hidden();
      if (!caller.withinTokenLifetime()) {
        throw new GroupProblem(401, "UNAUTHENTICATED", "Authentication required");
      }
    } catch (DataAccessException failure) {
      throw new GroupProblem(503, "AUTHORITY_UNAVAILABLE", "Authority unavailable");
    }
  }

  private static GroupProblem hidden() {
    return new GroupProblem(404, "NOT_FOUND", "Group not found");
  }
}
