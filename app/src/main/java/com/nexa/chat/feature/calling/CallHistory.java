package com.nexa.chat.feature.calling;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/** Scoped metadata projection. A future history source must enforce the same retention server-side. */
public final class CallHistory implements AutoCloseable {
    public enum Outcome { ENDED, REJECTED, CANCELLED, MISSED, BUSY, FAILED }

    public static final class Entry {
        public final UUID callId,conversation;
        public final Instant started;
        public final Outcome outcome;
        public final boolean incoming, video;
        private Entry(CallAdmission owner,Instant started,Outcome outcome){
            callId=owner.id;
            conversation=owner.chat.conversation;
            this.started=Objects.requireNonNull(started);
            this.outcome=Objects.requireNonNull(outcome);
            incoming=!owner.outgoing();
            video=owner.video;
        }
    }

    public interface Source {
        List<Entry> page(Scope session,boolean missedOnly,UUID before);
        void purgeBefore(Scope session,Instant cutoff);
    }

    private final Scope scope;
    private final Supplier<Scope> current;
    private final Clock clock;
    private final Map<UUID,Entry> rows=new LinkedHashMap<>();
    private boolean closed;
    public CallHistory(Scope scope,Supplier<Scope> current,Clock clock){
        this.scope=Objects.requireNonNull(scope);this.current=current;this.clock=clock;
    }

    private boolean active(){
        if(closed || !scope.equals(current.get())){close();return false;}
        var cutoff=clock.instant().minus(Duration.ofDays(90));
        rows.values().removeIf(row->!row.started.isAfter(cutoff));
        return true;
    }

    public boolean record(DirectCall call,Instant started){
        if(!active() || !scope.equals(call.scope.chat.session) || !call.scope.valid() || !call.terminal()
                || started.isAfter(clock.instant()) || !started.isAfter(clock.instant().minus(Duration.ofDays(90))))
            return false;
        return rows.putIfAbsent(call.id(),new Entry(call.scope,started,call.outcome()))==null;
    }

    public List<Entry> rows(boolean missedOnly){
        var result=new ArrayList<Entry>();
        if(active()) for(var row:rows.values())
            if(!missedOnly || row.incoming && row.outcome==Outcome.MISSED) result.add(row);
        result.sort(Comparator.comparing((Entry row)->row.started).thenComparing(row->row.callId).reversed());
        return Collections.unmodifiableList(result);
    }
    @Override public void close(){closed=true;rows.clear();}
}
