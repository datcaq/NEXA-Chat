package com.nexa.chat.feature.messaging.realtime;

import com.google.gson.JsonObject;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.*;
import okhttp3.*;

/** Disposable release only. All calls and callbacks belong to one serial foreground owner. */
public final class GroupLifecycle implements AutoCloseable {
    private static final String RELEASE = "8d0c85b6470fe9c4fca244be520ec0c60182f83403a752ea1cfa25ddc5aa7fb4";
    private final HttpUrl origin;
    private final UUID group;
    private final Scope scope;
    private final BooleanSupplier live;
    private final GroupAuthorityResolver.Transport transport;
    private final Executor main;
    private final BiConsumer<UUID,UUID> changed;
    private GroupCandidateWire authority;
    private Runnable cancel;
    private long generation;
    private boolean closed;

    public static GroupLifecycle attach(ForegroundAuthSession auth, Scope scope, HttpUrl origin, UUID group,
            String verifiedJar, OkHttpClient template, Executor main, BiConsumer<UUID,UUID> changed) {
        return new GroupLifecycle(scope,origin,group,verifiedJar,
                () -> auth.serverSessionId(scope.account(),scope.epoch()).filter(scope.sessionId()::equals).isPresent(),
                GroupAuthorityResolver.scoped(auth.scopedHttpClient(template,scope.account(),scope.epoch())),main,changed);
    }

    GroupLifecycle(Scope scope, HttpUrl origin, UUID group, String verifiedJar, BooleanSupplier live,
                   GroupAuthorityResolver.Transport transport, Executor main, BiConsumer<UUID,UUID> changed) {
        if (!RELEASE.equals(verifiedJar) || !origin.isHttps() || !origin.encodedPath().equals("/")
                || !("10.0.2.2".equals(origin.host()) || "127.0.0.1".equals(origin.host()))
                || (origin.port()!=36444 && origin.port()!=36445)) throw new IllegalArgumentException();
        GroupChatWire.groupPath(origin,group);
        this.scope=scope;
        this.origin=origin;
        this.group=group;
        this.live=live;
        this.transport=transport;
        this.main=main;
        this.changed=changed;
    }

    public static final class Result {
        public final int status;
        public final String code;
        public final UUID period;
        public final String role;

        private Result(int status, String code, UUID period, String role) {
            this.status=status;
            this.code=code;
            this.period=period;
            this.role=role;
        }
    }

    private boolean active() {
        if (!closed && !live.getAsBoolean()) close();
        return !closed && cancel==null;
    }

    private Request.Builder route(String path) {
        return new Request.Builder().url(GroupChatWire.groupPath(origin,group).addPathSegments(path).build())
                .header("Cache-Control","no-store");
    }

    public boolean discover(Consumer<Result> callback) {
        if (!active()) return false;
        authority=null;
        return execute(route("membership-authority").build(),callback);
    }

    public boolean currentPeriod(UUID target,Consumer<Result> callback) {
        if (!active() || authority==null || target==null
                || (!scope.account().equals(target) && !"OWNER".equals(authority.role))) return false;
        return execute(route("members/"+target+"/current-period").build(),callback);
    }

    public boolean leave(Consumer<Result> callback) {
        if (!active() || authority==null) return false;
        return execute(route("membership-periods/"+authority.period+"/leave")
                .post(RequestBody.create(new byte[0],null)).build(),callback);
    }

    private boolean manages(UUID target, UUID period) {
        return active() && authority!=null && "OWNER".equals(authority.role)
                && period!=null && target!=null && !scope.account().equals(target);
    }

    public boolean remove(UUID target, UUID period, Consumer<Result> callback) {
        if (!manages(target,period)) return false;
        return execute(route("members/"+target+"/periods/"+period).delete().build(),callback);
    }

    /** Caller retains operation for an identical explicit retry after an ambiguous result. */
    public boolean transfer(UUID operation, UUID target, UUID period, Consumer<Result> callback) {
        if (operation==null || !manages(target,period)) return false;
        JsonObject body=new JsonObject();
        body.addProperty("targetUserId",target.toString());
        body.addProperty("targetPeriodId",period.toString());
        return execute(route("ownership/"+operation).put(
                RequestBody.create(body.toString(),MediaType.get("application/json"))).build(),callback);
    }

    private boolean execute(Request request, Consumer<Result> callback) {
        long ticket=++generation;
        cancel=() -> {};
        Runnable abort=transport.execute(request,reply -> main.execute(() -> {
            if (closed || generation!=ticket || cancel==null) return;
            cancel=null;
            if (!active()) return;
            int status=reply==null ? 0 : reply.status;
            UUID period=null;
            String role=null;
            boolean write=!"GET".equals(request.method());
            if (!write && status==200) {
                try {
                    if (request.url().encodedPath().endsWith("/membership-authority")) {
                        authority=new GroupCandidateWire(group,scope.account(),scope.sessionId(),reply.body);
                        period=authority.period;
                        role=authority.role;
                    } else {
                        period=GroupChatWire.uuid(reply.body,"periodId");
                    }
                } catch (RuntimeException bad) { status=0; authority=null; }
            } else if (write && status==204) {
                UUID previous=authority.period;
                authority=null;
                changed.accept(group,previous);
            } else if (status==401 || status==404 || status==403) {
                authority=null;
            }
            if (!closed && generation==ticket && live.getAsBoolean())
                callback.accept(new Result(status,reply==null ? null : reply.code,period,role));
        }));
        if (generation==ticket && cancel!=null) cancel=abort;
        return true;
    }

    @Override public void close() {
        closed=true;
        authority=null;
        generation++;
        if (cancel!=null) cancel.run();
        cancel=null;
    }
}
