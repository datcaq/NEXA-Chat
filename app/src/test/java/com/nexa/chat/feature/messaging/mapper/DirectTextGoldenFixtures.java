package com.nexa.chat.feature.messaging.mapper;

import com.nexa.chat.feature.messaging.model.Conversation;
import com.nexa.chat.feature.messaging.model.ConversationType;
import com.nexa.chat.feature.messaging.model.Message;
import com.nexa.chat.feature.messaging.model.MessageType;

import java.util.Collections;

final class DirectTextGoldenFixtures {
    static final String CLIENT_ID = "33333333-3333-4333-8333-333333333333";
    static final String SERVER_ID = "abcdefab-4444-4444-8444-444444444444";
    static final String CONVERSATION_ID = "22222222-2222-4222-8222-222222222222";
    static final String SENDER_ID = "11111111-1111-4111-8111-111111111111";
    static final String FOREIGN_ID = "55555555-5555-4555-8555-555555555555";
    static final String BODY = "  Xin chào Việt Nam\nDòng thứ hai 🌏  ";
    static final String CREATED_AT = "2026-11-29T16:35:42.123456789Z";

    private DirectTextGoldenFixtures() {}

    static Conversation directConversation() {
        return new Conversation(CONVERSATION_ID, ConversationType.DIRECT);
    }

    static Message frozenMessage() {
        return frozenMessage(BODY);
    }

    static Message frozenMessage(String body) {
        return new Message(CLIENT_ID, CONVERSATION_ID, SENDER_ID, MessageType.TEXT, body);
    }

    static DirectTextSendCandidate sendCandidate(String body) {
        return new DirectTextSendCandidate(CLIENT_ID, "TEXT", body, Collections.emptyList(), null);
    }

    static DirectTextAcknowledgementCandidate acknowledgementCandidate() {
        return acknowledgementCandidate("42", CREATED_AT, true);
    }

    static DirectTextAcknowledgementCandidate acknowledgementCandidate(
            String sequence, String createdAt, Boolean persisted) {
        return new DirectTextAcknowledgementCandidate(CLIENT_ID, SERVER_ID, CONVERSATION_ID,
                SENDER_ID, sequence, createdAt, persisted);
    }
}
