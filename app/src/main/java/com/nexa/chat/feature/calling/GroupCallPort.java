package com.nexa.chat.feature.calling;

import java.util.UUID;

/** Capability OFF. No topology, endpoint or room token is assumed. */
public interface GroupCallPort extends AutoCloseable {
    interface Binding extends AutoCloseable {
        CallSession session();
        boolean subscribe(UUID admittedParticipant,boolean audio,boolean video);
        void leave(UUID operation);
        @Override void close();
    }
    /** Optional local engine callbacks. No SFU wire or endpoint is implied. */
    interface MediaBinding extends Binding {
        void description(boolean offer,String sdp);
        void candidate(IceCandidateQueue.Candidate ice);
        void removeTracks(UUID participant);
    }
    Binding join(CallAdmission scope,UUID operation,UUID connectionGeneration);
    @Override void close();

    /** The session owner calls retire on leave, removal, disband or session/visibility loss. */
    final class Owner implements AutoCloseable {
        private CallAdmission admission;
        private Binding active;
        private UUID generation;
        private final java.util.Set<UUID> departed=new java.util.HashSet<>();
        private final java.util.Set<UUID> used=new java.util.HashSet<>();
        public boolean current(CallAdmission expected,UUID source){
            if(active==null||expected!=admission||!generation.equals(source))return false;
            if(!admission.valid()){close();return false;}
            return true;
        }
        public boolean description(CallAdmission expected,UUID source,boolean offer,String sdp){
            if(!current(expected,source)||!(active instanceof MediaBinding)||sdp==null||sdp.trim().isEmpty())return false;
            ((MediaBinding)active).description(offer,sdp);return true;
        }
        public boolean candidate(CallAdmission expected,UUID source,IceCandidateQueue.Candidate ice){
            if(!current(expected,source)||!(active instanceof MediaBinding)||ice==null)return false;
            ((MediaBinding)active).candidate(ice);return true;
        }
        public void removed(CallAdmission expected,UUID source,UUID participant){
            if(!current(expected,source)||!expected.participants.contains(participant)||!departed.add(participant))return;
            if(expected.chat.session.account().equals(participant)||!(active instanceof MediaBinding))close();
            else ((MediaBinding)active).removeTracks(participant);
        }
        public boolean join(GroupCallPort port,CallAdmission owner,UUID generation,UUID operation){
            if(port==null || owner==null || owner.direct() || !owner.valid() || active!=null || generation==null || operation==null || used.contains(generation))
                return false;
            var result=port.join(owner,operation,generation);
            if(result==null) return false;
            if(!owner.valid() || !owner.id.equals(result.session().id())
                    || !owner.participants.containsAll(result.session().participants())){
                result.close();return false;
            }
            admission=owner;active=result;this.generation=generation;used.add(generation);return true;
        }
        public boolean subscribe(UUID participant,boolean audio,boolean video){
            if(active==null) return false;
            if(!admission.valid()){close();return false;}
            return !departed.contains(participant) && admission.participants.contains(participant) && active.session().participants().contains(participant)
                    && active.subscribe(participant,audio,video);
        }
        public void retire(CallAdmission expected){if(expected==admission)close();}
        public void leave(UUID operation){
            if(active==null) return;
            try { if(admission.valid()) active.leave(operation); } finally { close(); }
        }
        @Override public void close(){
            var old=active;active=null;admission=null;generation=null;departed.clear();
            if(old!=null) old.close();
        }
    }
}
