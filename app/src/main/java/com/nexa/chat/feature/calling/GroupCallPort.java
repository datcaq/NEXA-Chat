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
    Binding join(CallAdmission scope,UUID operation,UUID connectionGeneration);
    @Override void close();

    /** The session owner calls retire on leave, removal, disband or session/visibility loss. */
    final class Owner implements AutoCloseable {
        private CallAdmission admission;
        private Binding active;
        public boolean join(GroupCallPort port,CallAdmission owner,UUID generation,UUID operation){
            if(port==null || owner.direct() || !owner.valid() || active!=null || generation==null || operation==null)
                return false;
            var result=port.join(owner,operation,generation);
            if(result==null) return false;
            if(!owner.valid() || !owner.id.equals(result.session().id())
                    || !owner.participants.containsAll(result.session().participants())){
                result.close();return false;
            }
            admission=owner;active=result;return true;
        }
        public boolean subscribe(UUID participant,boolean audio,boolean video){
            if(active==null) return false;
            if(!admission.valid()){close();return false;}
            return admission.participants.contains(participant) && active.session().participants().contains(participant)
                    && active.subscribe(participant,audio,video);
        }
        public void retire(CallAdmission expected){if(expected==admission)close();}
        public void leave(UUID operation){
            if(active==null) return;
            try { if(admission.valid()) active.leave(operation); } finally { close(); }
        }
        @Override public void close(){
            var old=active;active=null;admission=null;
            if(old!=null) old.close();
        }
    }
}
