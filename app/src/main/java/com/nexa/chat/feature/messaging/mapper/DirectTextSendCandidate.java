package com.nexa.chat.feature.messaging.mapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Provisional local representation for CONTRACT-01F-r3 candidate tests. No shared wire approval. */
final class DirectTextSendCandidate {
    final String clientMessageId;
    final String type;
    final String body;
    final List<String> attachmentIds;
    final String replyToMessageId;

    DirectTextSendCandidate(String clientMessageId, String type, String body,
                            List<String> attachmentIds, String replyToMessageId) {
        this.clientMessageId = clientMessageId;
        this.type = type;
        this.body = body;
        this.attachmentIds = attachmentIds == null ? null
                : Collections.unmodifiableList(new ArrayList<>(attachmentIds));
        this.replyToMessageId = replyToMessageId;
    }
}
