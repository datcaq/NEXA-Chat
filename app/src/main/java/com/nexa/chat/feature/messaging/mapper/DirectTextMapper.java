package com.nexa.chat.feature.messaging.mapper;

import com.nexa.chat.feature.messaging.model.Conversation;
import com.nexa.chat.feature.messaging.model.ConversationType;
import com.nexa.chat.feature.messaging.model.Message;
import com.nexa.chat.feature.messaging.model.MessageType;
import com.nexa.chat.feature.messaging.model.ServerAcknowledgement;

import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

/**
 * Pure domain mapping for provisional CONTRACT-01F-r3 DIRECT/TEXT candidates.
 * UUID spelling, decimal encoding, UTC timestamp syntax, and the TEXT size cap
 * are candidate validation rules for local review.
 */
final class DirectTextMapper {
    private static final int MAX_CANDIDATE_BODY_BYTES = 16_000;
    private static final Pattern CANDIDATE_UUID = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern CANDIDATE_SEQUENCE = Pattern.compile("[1-9][0-9]{0,18}");
    private static final Pattern CANDIDATE_UTC_TIME = Pattern.compile(
            "[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{1,9})?Z");

    private DirectTextMapper() {}

    static Message toMessage(DirectTextSendCandidate candidate, Message frozenMessage,
                             Conversation conversation, String expectedSenderId) {
        requireFrozenDirectText(frozenMessage, conversation, expectedSenderId);
        if (candidate == null) throw new IllegalArgumentException("Missing send candidate");
        requireMatchingClientId(candidate.clientMessageId, frozenMessage);
        if (!MessageType.TEXT.name().equals(candidate.type)) {
            throw new IllegalArgumentException("Send candidate requires TEXT type");
        }
        if (candidate.attachmentIds == null) {
            throw new IllegalArgumentException("Missing candidate attachmentIds");
        }
        if (!candidate.attachmentIds.isEmpty() || candidate.replyToMessageId != null) {
            throw new IllegalArgumentException("Attachments and replies are unsupported in this TEXT slice");
        }
        requireCandidateBody(candidate.body);
        if (!frozenMessage.getContent().equals(candidate.body)) {
            throw new IllegalArgumentException("Candidate body differs from frozen message");
        }
        return frozenMessage;
    }

    /**
     * Validates the candidate shape. Applying an ACK in production requires an
     * adapter enforcing the approved authoritative persistence, authorization,
     * and current disclosure boundary. The candidate flag alone proves none of these.
     */
    static ServerAcknowledgement toAcknowledgement(DirectTextAcknowledgementCandidate candidate,
                                                    Message frozenMessage, Conversation conversation,
                                                    String expectedSenderId) {
        requireFrozenDirectText(frozenMessage, conversation, expectedSenderId);
        if (candidate == null) throw new IllegalArgumentException("Missing acknowledgement candidate");
        if (candidate.persisted == null) {
            throw new IllegalArgumentException("Missing candidate persisted evidence");
        }
        if (!candidate.persisted) {
            throw new IllegalArgumentException("Candidate persisted evidence must be true");
        }
        requireMatchingClientId(candidate.clientMessageId, frozenMessage);
        requireCandidateUuid(candidate.conversationId, "conversationId");
        if (!frozenMessage.getConversationId().equals(candidate.conversationId)) {
            throw new IllegalArgumentException("Candidate ACK conversation does not match");
        }
        requireCandidateUuid(candidate.senderId, "senderId");
        if (!frozenMessage.getSenderId().equals(candidate.senderId)) {
            throw new IllegalArgumentException("Candidate ACK sender does not match");
        }
        requireCandidateUuid(candidate.messageId, "messageId");
        long sequence = parseCandidateSequence(candidate.serverSequence);
        requireCandidateCreationTime(candidate.createdAt);
        return new ServerAcknowledgement(candidate.clientMessageId, candidate.messageId, sequence);
    }

    private static void requireFrozenDirectText(Message frozenMessage, Conversation conversation,
                                                String expectedSenderId) {
        if (frozenMessage == null) throw new IllegalArgumentException("Missing frozen message");
        if (conversation == null || conversation.getType() != ConversationType.DIRECT) {
            throw new IllegalArgumentException("Explicit DIRECT conversation context required");
        }
        requireCandidateUuid(conversation.getId(), "context conversationId");
        if (!conversation.getId().equals(frozenMessage.getConversationId())) {
            throw new IllegalArgumentException("Frozen message conversation does not match context");
        }
        requireCandidateUuid(expectedSenderId, "context senderId");
        if (!expectedSenderId.equals(frozenMessage.getSenderId())) {
            throw new IllegalArgumentException("Frozen message sender does not match context");
        }
        if (frozenMessage.getType() != MessageType.TEXT) {
            throw new IllegalArgumentException("Frozen message requires TEXT type");
        }
        if (frozenMessage.getAttachmentId() != null || frozenMessage.getReplyToId() != null) {
            throw new IllegalArgumentException("Attachments and replies are unsupported in this TEXT slice");
        }
        requireCandidateBody(frozenMessage.getContent());
    }

    private static void requireMatchingClientId(String clientMessageId, Message frozenMessage) {
        requireCandidateUuid(clientMessageId, "clientMessageId");
        if (!frozenMessage.getClientMessageId().equals(clientMessageId)) {
            throw new IllegalArgumentException("Candidate clientMessageId differs from frozen message");
        }
    }

    private static void requireCandidateUuid(String value, String field) {
        if (value == null) throw new IllegalArgumentException("Missing candidate " + field);
        if (!CANDIDATE_UUID.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid candidate " + field);
        }
    }

    private static void requireCandidateBody(String body) {
        if (body == null) throw new IllegalArgumentException("Missing candidate body");
        if (body.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c))) {
            throw new IllegalArgumentException("Blank candidate body");
        }
        int byteCount;
        try {
            byteCount = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(body)).remaining();
        } catch (CharacterCodingException invalidUnicode) {
            throw new IllegalArgumentException("Candidate body is invalid Unicode", invalidUnicode);
        }
        if (byteCount > MAX_CANDIDATE_BODY_BYTES) {
            throw new IllegalArgumentException("Candidate body exceeds 16000 UTF-8 bytes");
        }
    }

    private static long parseCandidateSequence(String value) {
        if (value == null) throw new IllegalArgumentException("Missing candidate serverSequence");
        if (!CANDIDATE_SEQUENCE.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid candidate serverSequence");
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException overflow) {
            throw new IllegalArgumentException("Candidate serverSequence exceeds signed long range");
        }
    }

    // Provisional format: a four-digit date, UTC Z, seconds, and at most nine fractional digits.
    private static void requireCandidateCreationTime(String value) {
        if (value == null) throw new IllegalArgumentException("Missing candidate createdAt");
        if (!CANDIDATE_UTC_TIME.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid candidate createdAt");
        }
        try {
            LocalDateTime.parse(value.substring(0, value.length() - 1));
        } catch (DateTimeParseException invalidTime) {
            throw new IllegalArgumentException("Invalid candidate createdAt");
        }
    }
}
