package com.nexa.chat.lab;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import com.nexa.chat.feature.messaging.v4.Package2Ports.GroupScan;

public final class GroupScanner {
    private GroupScanner() {}
    public static GroupScan bind(Scope scope, java.util.function.Supplier<Scope> active,
            okhttp3.Call.Factory http, okhttp3.HttpUrl origin, Runnable refresh) {
        if (!"com.nexa.chat.combined2585".equals(com.nexa.chat.BuildConfig.APPLICATION_ID)
                || !(http instanceof okhttp3.OkHttpClient) || !origin.isHttps()
                || !"127.0.0.1".equals(origin.host()) || origin.port()!=36444) return null;
        var api = new com.nexa.chat.feature.messaging.v4.Package2Http(
                scope,active,origin,(okhttp3.OkHttpClient)http);
        return new GroupScan() {
            public Preview inspect(String raw) {
                var row=api.previewGroup(raw);
                return new Preview() {
                    public String title() { return row.title; }
                    public java.time.Instant expires() { return row.expires; }
                    public void confirm() { row.confirm(); }
                };
            }
            public void refresh() { if (scope.equals(active.get())) refresh.run(); }
            public void close() { api.close(); }
        };
    }
}
