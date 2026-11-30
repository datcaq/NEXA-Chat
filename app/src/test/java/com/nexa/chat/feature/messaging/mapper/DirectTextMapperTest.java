package com.nexa.chat.feature.messaging.mapper;

import com.nexa.chat.feature.messaging.model.Conversation;
import com.nexa.chat.feature.messaging.model.ConversationType;
import com.nexa.chat.feature.messaging.model.Message;
import com.nexa.chat.feature.messaging.model.MessageStatus;
import com.nexa.chat.feature.messaging.model.MessageType;
import com.nexa.chat.feature.messaging.model.OutboxEntry;
import com.nexa.chat.feature.messaging.model.OutboxState;
import com.nexa.chat.feature.messaging.model.ServerAcknowledgement;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.nexa.chat.feature.messaging.mapper.DirectTextGoldenFixtures.*;
import static org.junit.Assert.*;

public class DirectTextMapperTest {
    private final Conversation direct = directConversation();
    private final Message frozen = frozenMessage();

    @Test public void gf01ValidDirectTextReturnsFrozenMessage() {
        Message mapped = mapSend(sendCandidate(BODY));
        assertSame(frozen, mapped);
        assertEquals(CLIENT_ID, mapped.getClientMessageId());
        assertEquals(CONVERSATION_ID, mapped.getConversationId());
        assertEquals(SENDER_ID, mapped.getSenderId());
        assertEquals(MessageType.TEXT, mapped.getType());
        assertNull(mapped.getAttachmentId());
        assertNull(mapped.getReplyToId());
    }

    @Test public void gf02PreservesExactUnicodeAndWhitespace() {
        Message mapped = mapSend(sendCandidate("  Xin chào Việt Nam\nDòng thứ hai 🌏  "));
        assertEquals("  Xin chào Việt Nam\nDòng thứ hai 🌏  ", mapped.getContent());
    }

    @Test public void gf03ReplayRetainsIdentityAndMapsAckDeterministically() {
        DirectTextSendCandidate send = sendCandidate(BODY);
        assertSame(frozen, mapSend(send));
        assertSame(frozen, mapSend(send));

        DirectTextAcknowledgementCandidate acknowledgement = acknowledgementCandidate();
        assertGoldenAck(mapAck(acknowledgement), 42L);
        assertGoldenAck(mapAck(acknowledgement), 42L);
    }

    @Test public void gf04RejectsChangedFrozenBodyOrClientId() {
        assertThrows(IllegalArgumentException.class, () -> mapSend(sendCandidate(BODY.trim())));
        assertThrows(IllegalArgumentException.class, () -> mapSend(sendCandidate(
                "  Xin cha\u0300o Việt Nam\nDòng thứ hai 🌏  ")));
        DirectTextSendCandidate differentId = new DirectTextSendCandidate(
                FOREIGN_ID, "TEXT", BODY, Collections.emptyList(), null);
        assertThrows(IllegalArgumentException.class, () -> mapSend(differentId));
    }

    @Test public void gf05RejectsForeignOrUnsupportedContext() {
        DirectTextSendCandidate send = sendCandidate(BODY);
        Conversation foreign = new Conversation(FOREIGN_ID, ConversationType.DIRECT);
        Conversation group = new Conversation(CONVERSATION_ID, ConversationType.GROUP);
        assertThrows(IllegalArgumentException.class,
                () -> DirectTextMapper.toMessage(send, frozen, foreign, SENDER_ID));
        assertThrows(IllegalArgumentException.class,
                () -> DirectTextMapper.toMessage(send, frozen, direct, FOREIGN_ID));
        assertThrows(IllegalArgumentException.class,
                () -> DirectTextMapper.toMessage(send, frozen, group, SENDER_ID));
        assertThrows(IllegalArgumentException.class,
                () -> DirectTextMapper.toMessage(send, frozen, null, SENDER_ID));
        assertThrows(IllegalArgumentException.class,
                () -> DirectTextMapper.toMessage(send, frozen, direct, null));
        assertThrows(IllegalArgumentException.class,
                () -> DirectTextMapper.toAcknowledgement(acknowledgementCandidate(), frozen, group, SENDER_ID));
    }

    @Test public void gf06RejectsUnsupportedTypesMediaAndReplyTargets() {
        for (String type : new String[]{"IMAGE", "VIDEO", "FILE", "VOICE", "FUTURE", "text"}) {
            assertThrows(IllegalArgumentException.class, () -> mapSend(new DirectTextSendCandidate(
                    CLIENT_ID, type, BODY, Collections.emptyList(), null)));
        }
        assertThrows(IllegalArgumentException.class, () -> mapSend(new DirectTextSendCandidate(
                CLIENT_ID, "TEXT", BODY, Collections.singletonList(FOREIGN_ID), null)));
        assertThrows(IllegalArgumentException.class, () -> mapSend(new DirectTextSendCandidate(
                CLIENT_ID, "TEXT", BODY, Collections.singletonList(null), null)));
        assertThrows(IllegalArgumentException.class, () -> mapSend(new DirectTextSendCandidate(
                CLIENT_ID, "TEXT", BODY, Collections.emptyList(), FOREIGN_ID)));
        Message frozenWithAttachment = new Message(CLIENT_ID, CONVERSATION_ID, SENDER_ID,
                MessageType.TEXT, BODY, FOREIGN_ID, null, null, null, null);
        Message frozenWithImage = new Message(CLIENT_ID, CONVERSATION_ID, SENDER_ID,
                MessageType.IMAGE, BODY);
        DirectTextSendCandidate send = sendCandidate(BODY);
        assertThrows(IllegalArgumentException.class,
                () -> DirectTextMapper.toMessage(send, frozenWithAttachment, direct, SENDER_ID));
        assertThrows(IllegalArgumentException.class,
                () -> DirectTextMapper.toMessage(send, frozenWithImage, direct, SENDER_ID));
    }

    @Test public void gf07RejectsInvalidRequiredSendValues() {
        assertThrows(IllegalArgumentException.class, () -> mapSend(null));
        for (String clientId : new String[]{null, "", "   ", "bad-id", " " + CLIENT_ID}) {
            assertThrows(IllegalArgumentException.class, () -> mapSend(new DirectTextSendCandidate(
                    clientId, "TEXT", BODY, Collections.emptyList(), null)));
        }
        for (String body : new String[]{null, "", " \n\t", "\u00a0", "\ud800"}) {
            assertThrows(IllegalArgumentException.class, () -> mapSend(sendCandidate(body)));
        }
        assertThrows(IllegalArgumentException.class, () -> mapSend(new DirectTextSendCandidate(
                CLIENT_ID, null, BODY, Collections.emptyList(), null)));
        assertThrows(IllegalArgumentException.class, () -> mapSend(new DirectTextSendCandidate(
                CLIENT_ID, "TEXT", BODY, null, null)));
    }

    @Test public void gf08MapsOnlySuppliedAcknowledgementEvidence() {
        assertGoldenAck(mapAck(acknowledgementCandidate()), 42L);
    }

    @Test public void gf09RejectsMissingOrMismatchedAckEvidence() {
        assertThrows(IllegalArgumentException.class, () -> mapAck(null));
        for (Boolean persisted : new Boolean[]{null, false}) {
            assertThrows(IllegalArgumentException.class, () -> mapAck(
                    acknowledgementCandidate("42", CREATED_AT, persisted)));
        }
        for (String serverId : new String[]{null, "", "invalid-uuid", "ABCDEFAB-4444-4444-8444-444444444444"}) {
            assertThrows(IllegalArgumentException.class, () -> mapAck(new DirectTextAcknowledgementCandidate(
                    CLIENT_ID, serverId, CONVERSATION_ID, SENDER_ID, "42", CREATED_AT, true)));
        }
        assertThrows(IllegalArgumentException.class, () -> mapAck(new DirectTextAcknowledgementCandidate(
                FOREIGN_ID, SERVER_ID, CONVERSATION_ID, SENDER_ID, "42", CREATED_AT, true)));
        assertThrows(IllegalArgumentException.class, () -> mapAck(new DirectTextAcknowledgementCandidate(
                CLIENT_ID, SERVER_ID, FOREIGN_ID, SENDER_ID, "42", CREATED_AT, true)));
        assertThrows(IllegalArgumentException.class, () -> mapAck(new DirectTextAcknowledgementCandidate(
                CLIENT_ID, SERVER_ID, CONVERSATION_ID, FOREIGN_ID, "42", CREATED_AT, true)));
    }

    @Test public void gf10ValidatesCandidateDecimalSequenceBoundaries() {
        assertGoldenAck(mapAck(acknowledgementCandidate("1", CREATED_AT, true)), 1L);
        assertGoldenAck(mapAck(acknowledgementCandidate("9223372036854775807", CREATED_AT, true)),
                Long.MAX_VALUE);
        for (String value : new String[]{null, "", "0", "-1", "+1", "01", " 42", "42 ",
                "4.2", "4e2", "４２", "9223372036854775808", "10000000000000000000"}) {
            assertThrows(IllegalArgumentException.class, () -> mapAck(
                    acknowledgementCandidate(value, CREATED_AT, true)));
        }
    }

    @Test public void gf11ValidatesCandidateUtcTimestamp() {
        for (String value : new String[]{CREATED_AT, "2024-02-29T00:00:00Z", "2026-11-29T16:35:42.1Z"}) {
            assertGoldenAck(mapAck(acknowledgementCandidate("42", value, true)), 42L);
        }
        for (String value : new String[]{null, "", "2026-02-29T16:35:42Z", "2026-11-29T24:00:00Z",
                "2026-11-29T16:35:60Z", "2026-11-29T16:35Z", "2026-11-29T16:35:42+00:00",
                "2026-11-29T16:35:42.1234567890Z", "2026-11-29T16:35:42z", CREATED_AT + " "}) {
            assertThrows(IllegalArgumentException.class, () -> mapAck(
                    acknowledgementCandidate("42", value, true)));
        }
    }

    @Test public void gf12ValidatesProvisionalUtf8ByteLimit() {
        String atLimit = "é".repeat(7998) + "🌏";
        String overLimit = atLimit + "a";
        assertEquals(16_000, atLimit.getBytes(StandardCharsets.UTF_8).length);
        assertEquals(16_001, overLimit.getBytes(StandardCharsets.UTF_8).length);
        Message accepted = frozenMessage(atLimit);
        assertSame(accepted, DirectTextMapper.toMessage(sendCandidate(atLimit), accepted, direct, SENDER_ID));
        Message rejected = frozenMessage(overLimit);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> DirectTextMapper.toMessage(sendCandidate(overLimit), rejected, direct, SENDER_ID));
        assertEquals("Candidate body exceeds 16000 UTF-8 bytes", error.getMessage());
    }

    @Test public void gf13MappingDoesNotChangeFrozenMessageOrPendingOutbox() {
        OutboxEntry pending = OutboxEntry.draft(frozen).transitionTo(OutboxState.PENDING);
        assertSame(frozen, mapSend(sendCandidate(BODY)));
        assertGoldenAck(mapAck(acknowledgementCandidate()), 42L);
        assertThrows(IllegalArgumentException.class, () -> mapSend(sendCandidate(BODY + "!")));
        assertThrows(IllegalArgumentException.class, () -> mapAck(
                acknowledgementCandidate(null, CREATED_AT, true)));

        assertSame(frozen, pending.getMessage());
        assertEquals(OutboxState.PENDING, pending.getState());
        assertNull(pending.getAcknowledgement());
        assertEquals(MessageStatus.NONE, pending.getReceiptStatus());
        assertEquals(CLIENT_ID, frozen.getClientMessageId());
        assertEquals(CONVERSATION_ID, frozen.getConversationId());
        assertEquals(SENDER_ID, frozen.getSenderId());
        assertEquals(MessageType.TEXT, frozen.getType());
        assertEquals(BODY, frozen.getContent());
        assertNull(frozen.getCreatedAt());
        assertNull(frozen.getEditedAt());
        assertNull(frozen.getRevokedAt());
    }

    @Test public void gf14CandidateDefensivelyCopiesAttachments() {
        List<String> original = new ArrayList<>();
        DirectTextSendCandidate empty = new DirectTextSendCandidate(CLIENT_ID, "TEXT", BODY, original, null);
        original.add(FOREIGN_ID);
        DirectTextSendCandidate nonempty = new DirectTextSendCandidate(CLIENT_ID, "TEXT", BODY, original, null);
        original.clear();

        assertTrue(empty.attachmentIds.isEmpty());
        assertSame(frozen, mapSend(empty));
        assertEquals(Collections.singletonList(FOREIGN_ID), nonempty.attachmentIds);
        assertThrows(UnsupportedOperationException.class, () -> nonempty.attachmentIds.clear());
        assertThrows(IllegalArgumentException.class, () -> mapSend(nonempty));
    }

    @Test public void gf15DeterministicRejectionDistinguishesAbsentAndInvalidEvidence() {
        DirectTextAcknowledgementCandidate missing = acknowledgementCandidate("42", CREATED_AT, null);
        DirectTextAcknowledgementCandidate invalid = acknowledgementCandidate("42", CREATED_AT, false);
        DirectTextSendCandidate changed = sendCandidate(BODY + "!");
        for (int attempt = 0; attempt < 2; attempt++) {
            assertEquals("Missing candidate persisted evidence",
                    assertThrows(IllegalArgumentException.class, () -> mapAck(missing)).getMessage());
            assertEquals("Candidate persisted evidence must be true",
                    assertThrows(IllegalArgumentException.class, () -> mapAck(invalid)).getMessage());
            assertEquals("Candidate body differs from frozen message",
                    assertThrows(IllegalArgumentException.class, () -> mapSend(changed)).getMessage());
        }
    }

    @Test public void rejectsAckForFrozenAttachment() {
        Message withAttachment = new Message(CLIENT_ID, CONVERSATION_ID, SENDER_ID,
                MessageType.TEXT, BODY, FOREIGN_ID, null, null, null, null);
        assertFrozenAckRejected(withAttachment, "Attachments and replies are unsupported in this TEXT slice");
    }

    @Test public void rejectsAckForFrozenReply() {
        Message withReply = new Message(CLIENT_ID, CONVERSATION_ID, SENDER_ID,
                MessageType.TEXT, BODY, null, FOREIGN_ID, null, null, null);
        assertFrozenAckRejected(withReply, "Attachments and replies are unsupported in this TEXT slice");
    }

    @Test public void rejectsAckForFrozenBlankBody() {
        assertFrozenAckRejected(frozenMessage(" \n\u00a0"), "Blank candidate body");
    }

    @Test public void rejectsAckForFrozenMalformedUnicode() {
        assertFrozenAckRejected(frozenMessage("hello\ud800"), "Candidate body is invalid Unicode");
    }

    @Test public void rejectsAckForFrozenOversizeBody() {
        String body = "é".repeat(7998) + "🌏a";
        assertEquals(16_001, body.getBytes(StandardCharsets.UTF_8).length);
        assertFrozenAckRejected(frozenMessage(body), "Candidate body exceeds 16000 UTF-8 bytes");
    }

    private void assertFrozenAckRejected(Message message, String expectedError) {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> DirectTextMapper.toAcknowledgement(acknowledgementCandidate(), message, direct, SENDER_ID));
        assertEquals(expectedError, error.getMessage());
    }

    private Message mapSend(DirectTextSendCandidate candidate) {
        return DirectTextMapper.toMessage(candidate, frozen, direct, SENDER_ID);
    }

    private ServerAcknowledgement mapAck(DirectTextAcknowledgementCandidate candidate) {
        return DirectTextMapper.toAcknowledgement(candidate, frozen, direct, SENDER_ID);
    }

    private static void assertGoldenAck(ServerAcknowledgement actual, long expectedSequence) {
        assertEquals(CLIENT_ID, actual.getClientMessageId());
        assertEquals(SERVER_ID, actual.getServerMessageId());
        assertEquals(expectedSequence, actual.getServerSequence());
    }
}
