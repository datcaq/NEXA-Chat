package com.nexa.chat.backend.groups;

import com.nexa.chat.backend.conversation.ConversationRepository;
import com.nexa.chat.backend.conversation.MemberRepository;
import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Shared GROUP writer admission prerequisite. Call within the transaction that uses the result. */
@Service
public class GroupMessageMembershipFence {
  private final ConversationRepository conversations;
  private final MemberRepository members;
  private final GroupDirectory directory;

  public GroupMessageMembershipFence(ConversationRepository conversations, MemberRepository members,
      GroupDirectory directory) {
    this.conversations = conversations;
    this.members = members;
    this.directory = directory;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void requireActive(VerifiedCaller caller, UUID conversationId) {
    if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
      throw unavailable();
    }
    if (caller == null || !caller.withinTokenLifetime()) throw unauthenticated();
    try {
      // Lock the shared conversation first, as in GroupService's invitation writers.
      var group = conversations.lock(conversationId)
          .filter(conversation -> "GROUP".equals(conversation.type))
          .orElseThrow(GroupMessageMembershipFence::notFound);
      directory.requireExistingUser(caller.userId(), caller.sessionId());
      if (!caller.withinTokenLifetime()) throw unauthenticated();
      if (!members.existsByConversationIdAndUserIdAndStatus(group.id, caller.userId(), "ACTIVE")) {
        throw notFound();
      }
    } catch (DataAccessException failure) {
      throw unavailable();
    } catch (GroupProblem failure) {
      if (failure.status == 503) throw unavailable();
      throw failure;
    }
  }

  private static GroupProblem notFound() {
    return new GroupProblem(404, "NOT_FOUND", "Group not found");
  }

  private static GroupProblem unauthenticated() {
    return new GroupProblem(401, "UNAUTHENTICATED", "Authentication required");
  }

  private static GroupProblem unavailable() {
    return new GroupProblem(503, "AUTHORITY_UNAVAILABLE", "Authority unavailable");
  }
}
