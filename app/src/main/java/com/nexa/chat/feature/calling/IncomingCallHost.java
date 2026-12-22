package com.nexa.chat.feature.calling;

import java.util.*;
import java.util.function.*;
import static com.nexa.chat.feature.calling.CallStateMachine.State;

/**
 * One retained main-thread binding per authenticated DIRECT generation.
 * Feed only INVITEs already verified by the signaling dispatcher. Use
 * controller::incoming to attach to the existing panel and policyTimer for ringing.
 */
public final class IncomingCallHost implements AutoCloseable {
    public enum Result { RINGING, BUSY, DUPLICATE, RETIRED }
    private final UUID generation;
    private final Supplier<UUID> current;
    private final Predicate<DirectCall> install;
    private final BooleanSupplier occupied;
    private final Set<UUID> seen=new HashSet<>();
    private DirectCall active;
    private boolean closed,foreground;

    public IncomingCallHost(UUID generation,Supplier<UUID> current,BooleanSupplier occupied,
                            Predicate<DirectCall> install){
        this.generation=Objects.requireNonNull(generation);
        this.current=Objects.requireNonNull(current);
        this.occupied=Objects.requireNonNull(occupied);
        this.install=Objects.requireNonNull(install);
    }
    private boolean valid(){
        if(!closed&&(!generation.equals(current.get())||active!=null&&!active.terminal()&&!active.scope.valid()))close();
        return !closed;
    }
    public Result invite(UUID source,DirectCall next){
        Objects.requireNonNull(next);
        if(!generation.equals(source)){
            if(next!=active)next.close();
            return Result.RETIRED;
        }
        if(valid()&&seen.contains(next.id())){
            if(next!=active)next.close();
            return Result.DUPLICATE;
        }
        if(!valid()||!next.scope.valid()||!next.scope.direct()
                ||next.scope.outgoing()||next.state()!=State.INCOMING){
            next.close();return Result.RETIRED;
        }
        seen.add(next.id());
        if(!foreground||occupied.getAsBoolean()||active!=null&&!active.terminal()){
            next.hangup();return Result.BUSY;
        }
        active=next;
        if(!install.test(next)||!valid()){
            next.close();active=null;return Result.RETIRED;
        }
        return Result.RINGING;
    }
    public void foreground(boolean visible){
        foreground=visible;
        if(valid()&&active!=null&&!active.terminal())active.foreground(visible);
    }
    public boolean accept(CallAdmission target){
        return valid()&&foreground&&active!=null&&active.scope==target&&active.accept();
    }
    public boolean reject(CallAdmission target){
        if(!valid()||active==null||active.scope!=target||active.state()!=State.INCOMING)return false;
        active.hangup();return true;
    }
    public State state(){
        if(!valid())return State.ENDED;
        return active==null?State.IDLE:active.state();
    }
    /** Rotation detaches the view only. Final destruction or generation loss retires media. */
    public void destroy(boolean rotating){if(rotating)foreground(false);else close();}
    public void close(){
        if(closed)return;
        closed=true;
        if(active!=null)active.close();
        active=null;seen.clear();
    }
}
