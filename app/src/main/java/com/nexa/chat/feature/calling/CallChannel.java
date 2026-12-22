package com.nexa.chat.feature.calling;

import java.util.*;
import java.util.function.LongSupplier;
import static com.nexa.chat.feature.calling.CallSignalingPort.Kind;

/** Internal envelope after authenticated decoding. No public spelling or socket is implied. */
public final class CallChannel implements AutoCloseable {
    public static final long RING_MS=30_000, REPLAY_MS=60_000;
    private final CallAdmission owner;
    private final CallSignalingDispatcher dispatcher;
    private final LongSupplier clock;
    private final Set<UUID> generations=new HashSet<>();
    private UUID generation;
    private long lostAt;
    private boolean closed;

    public CallChannel(CallAdmission owner,UUID generation,CallSignalingDispatcher dispatcher,LongSupplier clock){
        this.owner=Objects.requireNonNull(owner);
        this.generation=Objects.requireNonNull(generation);
        this.dispatcher=Objects.requireNonNull(dispatcher);
        this.clock=Objects.requireNonNull(clock);
        generations.add(generation);
    }

    public static final class Frame {
        public final CallAdmission admission;
        public final UUID generation, participant;
        public final CallSignalingDispatcher.Signal signal;
        public Frame(CallAdmission admission, UUID generation, UUID participant, CallSignalingDispatcher.Signal signal){
            this.admission=Objects.requireNonNull(admission);
            this.generation=Objects.requireNonNull(generation);
            this.participant=Objects.requireNonNull(participant);
            this.signal=Objects.requireNonNull(signal);
        }
    }

    public boolean receive(Frame frame){
        if(!owner.valid()) close();
        if(closed || frame.admission!=owner || !frame.generation.equals(generation)) return false;
        var s=frame.signal;
        if(s.type==Kind.JOIN || s.type==Kind.LEAVE) return false; // only the SFU owner can consume these
        if(s.type==Kind.OFFER || s.type==Kind.ANSWER){
            if(!validDescription(s.sdp,owner.video)) return false;
        }
        return dispatcher.receive(owner,frame.participant,s);
    }

    static boolean validDescription(String value, boolean video){
        if(value==null || value.length()>262144 || value.indexOf(0)>=0) return false;
        String normalized=value.replace("\r\n","\n");
        if(!normalized.startsWith("v=0\n") || !normalized.contains("\na=fingerprint:")
                || !normalized.contains("\na=ice-ufrag:") || !normalized.contains("\na=ice-pwd:")) return false;
        int audio=0, cameras=0;
        for(String line:normalized.split("\n")){
            if(line.startsWith("m=audio ")) audio++;
            else if(line.startsWith("m=video ")) cameras++;
            else if(line.startsWith("m=")) return false;
        }
        return audio==1 && cameras==(video?1:0);
    }

    public void disconnected(UUID current){
        if(!closed && current!=null && current.equals(generation)){
            generation=null;
            lostAt=clock.getAsLong();
            dispatcher.disconnected(owner);
        }
    }

    /** Caller must reconcile authoritative state first. No cached frame is replayed here. */
    public boolean resume(CallAdmission verified,UUID fresh){
        if(closed || verified!=owner || generation!=null || fresh==null || generations.contains(fresh)) return false;
        long elapsed=clock.getAsLong()-lostAt;
        if(!owner.valid() || elapsed<0 || elapsed>REPLAY_MS || dispatcher.finished()){close();return false;}
        generations.add(fresh);
        generation=fresh;
        return true;
    }

    @Override public void close(){
        if(closed) return;
        closed=true;
        generation=null;
        generations.clear();
        dispatcher.close();
    }
}
