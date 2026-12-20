package com.nexa.chat.feature.calling;

import com.google.gson.JsonObject;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import java.util.UUID;

/** Single-use gate for a disconnected ACCEPTED caller. Never retains media payloads. */
public final class PreOfferRecovery {
    private final ChatAdmission original;
    private final UUID call, generation, subscription;
    private final long disconnected;
    private boolean consumed;
    private final String mode;

    public PreOfferRecovery(ChatAdmission original, UUID call, UUID generation, UUID subscription,
                            long disconnected, boolean offerStarted, boolean video) {
        this.mode=video?"VIDEO":"VOICE";
        this.original=original;
        this.call=call;
        this.generation=generation;
        this.subscription=subscription;
        this.disconnected=disconnected;
        consumed=offerStarted||original.type!=com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type.DIRECT;
    }

    /** Only after new call.ready. The server independently checks its disconnect clock and phase. */
    public synchronized boolean reconcile(ChatAdmission current, UUID fresh, UUID sub,
                                          long now, JsonObject history) {
        if(consumed)return false;
        consumed=true;
        if(current==null||fresh==null||sub==null||disconnected<0||now<disconnected||
                now-disconnected>CallChannel.REPLAY_MS||generation.equals(fresh)||subscription.equals(sub)
                ||!original.session.equals(current.session)||!original.conversation.equals(current.conversation)
                ||!original.lineage.equals(current.lineage)||original.visibility!=current.visibility
                ||original.type!=current.type||history==null)return false;
        try{
            if(history.size()!=4||!"call.history".equals(CandidateCalls.text(history,"type"))
                    ||!fresh.equals(CandidateCalls.uuid(history,"connectionGeneration"))
                    ||!original.conversation.equals(CandidateCalls.uuid(history,"conversationId")))return false;
            var rows=history.getAsJsonArray("items");
            if(rows.size()>50)return false;
            boolean accepted=false;
            for(var item:rows){
                var row=item.getAsJsonObject();
                if(call.equals(CandidateCalls.uuid(row,"callId"))){
                    if(accepted||row.size()!=5||!"ACCEPTED".equals(CandidateCalls.text(row,"state"))
                            ||!mode.equals(CandidateCalls.text(row,"mode"))||CandidateCalls.text(row,"started").isEmpty()
                            ||!row.get("ended").isJsonNull())return false;
                    accepted=true;
                }
            }
            return accepted;
        }catch(RuntimeException invalid){return false;}
    }
}
