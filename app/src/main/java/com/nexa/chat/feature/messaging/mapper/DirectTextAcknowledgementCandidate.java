package com.nexa.chat.feature.messaging.mapper;

/** Provisional local representation for CONTRACT-01F-r3 candidate tests. No shared wire approval. */
final class DirectTextAcknowledgementCandidate {
    final String clientMessageId;
    final String messageId;
    final String conversationId;
    final String senderId;
    final String serverSequence;
    final String createdAt;
    final Boolean persisted;

    DirectTextAcknowledgementCandidate(String clientMessageId, String messageId, String conversationId,
                                       String senderId, String serverSequence, String createdAt,
                                       Boolean persisted) {
        this.clientMessageId = clientMessageId;
        this.messageId = messageId;
        this.conversationId = conversationId;
        this.senderId = senderId;
        this.serverSequence = serverSequence;
        this.createdAt = createdAt;
        this.persisted = persisted;
    }
}
