package com.nexa.chat.lab;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import com.nexa.chat.feature.messaging.v4.Package2Ports.GroupScan;

public final class GroupScanner {
    private GroupScanner() {}
    public static GroupScan bind(Scope scope, java.util.function.Supplier<Scope> active,
            okhttp3.Call.Factory http, okhttp3.HttpUrl origin, Runnable refresh) {
        return null;
    }
}
