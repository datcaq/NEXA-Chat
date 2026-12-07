package com.nexa.chat.feature.messaging.realtime;

import java.util.UUID;

/** One frozen DIRECT operation, retained across transport generations. */
final class PendingDirectSend {
    private DirectRealtimeClient.Operation operation;
    private DirectRealtimeClient.Settlement settlement;

    DirectRealtimeClient.Operation operation() { return operation; }
    DirectRealtimeClient.Settlement settlement() { return settlement; }

    DirectRealtimeClient.Operation begin(UUID authority, String body) {
        if (operation != null) throw new IllegalStateException("Unsettled direct operation");
        operation = new DirectRealtimeClient.Operation(UUID.randomUUID(), authority, body);
        settlement = DirectRealtimeClient.Settlement.PENDING;
        return operation;
    }

    boolean settle(UUID key, DirectRealtimeClient.Settlement update) {
        if (operation == null || !operation.clientMessageId().equals(key)) return false;
        settlement = update;
        if (update == DirectRealtimeClient.Settlement.SENT) operation = null;
        return true;
    }

    void clear() {
        operation = null;
        settlement = null;
    }
}
