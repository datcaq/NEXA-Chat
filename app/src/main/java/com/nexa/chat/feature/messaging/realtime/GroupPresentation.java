package com.nexa.chat.feature.messaging.realtime;

import java.util.List;

/**
 * TV2 presentation for one verified GROUP authority. All calls run on the UI thread.
 * A replacement authority receives a separate instance. Never persist rows in saved state.
 */
public interface GroupPresentation {
    interface View {
        /** Replace synchronously, including pending indicators. Do not queue or retain the input. */
        void replace(List<GroupChatWire.Message> rows, boolean historyAvailable,
                     boolean messagingAllowed, int pendingCount);

        /** Synchronously remove all protected content and disable actions. Must be idempotent. */
        void clear();
    }

    interface Binding {
        /** Safe to queue: reads the current scope at execution and captures no rows. */
        void redraw();
        /** Call before detaching this view. A delayed detach cannot dismiss its replacement. */
        void detach();
    }

    Binding attach(View view);

    /** Terminal for this period handle. Call on observed retirement or session loss. */
    void invalidate();
}
