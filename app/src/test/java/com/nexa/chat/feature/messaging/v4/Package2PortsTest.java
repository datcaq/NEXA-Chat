package com.nexa.chat.feature.messaging.v4;

import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.util.*;
import org.junit.Test;
import static java.util.UUID.randomUUID;
import static org.junit.Assert.*;

/** In-process fixture only. No provider, fake QR identity, public action or invented route. */
public class Package2PortsTest implements Package2Ports.Account,Package2Ports.Group,Package2Ports.Identity {
    private Scope live=new Scope(randomUUID(),randomUUID(),randomUUID());
    private ChatAdmission group=new ChatAdmission(live,Type.GROUP,randomUUID(),randomUUID(),1);
    private UUID intent;
    private final Set<UUID> cancelled=new HashSet<>();

    private void requireOwner(Scope owner){
        if(owner==null || owner!=live) throw new IllegalStateException();
    }

    public void requestRecovery(char[] phone){Arrays.fill(phone,'\0');}
    public void reset(char[] proof,char[] password){
        Arrays.fill(proof,'\0');Arrays.fill(password,'\0');live=null;
    }
    public void requestPhone(Scope owner,char[] phone,char[] password){
        requireOwner(owner);
        Arrays.fill(phone,'\0');Arrays.fill(password,'\0');
    }
    public void confirmPhone(Scope owner,char[] phone,char[] proof){
        requireOwner(owner);
        Arrays.fill(phone,'\0');Arrays.fill(proof,'\0');live=null;
    }
    public void deletionIntent(Scope owner,UUID operation,char[] password,boolean confirmed){
        requireOwner(owner);
        Arrays.fill(password,'\0');
        if(!confirmed || intent!=null && !intent.equals(operation)) throw new IllegalArgumentException();
        intent=operation;
    }
    public void cancelDeletion(UUID operation,char[] phone,char[] password){throw new UnsupportedOperationException();}
    public void issue(Scope owner,Display display){requireOwner(owner);throw new UnsupportedOperationException();}
    public QrInvitationAdapter.Identity verify(Scope owner,char[] code){
        requireOwner(owner);Arrays.fill(code,'\0');return null;
    }
    public void revoke(Scope owner){throw new UnsupportedOperationException();}
    private void requireGroup(ChatAdmission actor){
        requireOwner(actor.session);
        if(actor!=group) throw new IllegalStateException();
    }
    public void cancelInvitation(ChatAdmission actor,UUID invitation){
        requireGroup(actor);cancelled.add(invitation);
    }
    public void disband(ChatAdmission actor,UUID operation){
        requireGroup(actor);group=null;
    }

    @Test public void phoneConfirmationRetiresSession(){
        var original=live;
        requestPhone(original,new char[1],new char[1]);
        confirmPhone(original,new char[1],new char[1]);
        assertThrows(IllegalStateException.class,()->requestPhone(original,new char[1],new char[1]));
    }
    @Test public void resetRetiresAndDoesNotRetainProof(){
        char[] proof={'x'};
        requestRecovery(new char[1]);
        reset(proof,new char[1]);
        assertEquals(0,proof[0]);assertNull(live);
    }
    @Test public void intentRequiresConfirmationAndDoesNotDeleteAccount(){
        UUID op=randomUUID();
        assertThrows(IllegalArgumentException.class,()->deletionIntent(live,op,new char[1],false));
        deletionIntent(live,op,new char[1],true);
        deletionIntent(live,op,new char[1],true);
        assertNotNull(live);
        assertThrows(UnsupportedOperationException.class,()->cancelDeletion(op,new char[0],new char[0]));
    }
    @Test public void noLocallyVerifiedQrOrRevoke(){
        assertThrows(UnsupportedOperationException.class,()->issue(live,(opaque,expiry)->fail()));
        assertNull(verify(live,new char[1]));
        assertThrows(UnsupportedOperationException.class,()->revoke(live));
    }
    @Test public void invitationReplayAndRetirement(){
        var old=group;
        UUID invitation=randomUUID();
        cancelInvitation(old,invitation);
        cancelInvitation(old,invitation);
        assertEquals(1,cancelled.size());
        disband(old,randomUUID());
        assertThrows(IllegalStateException.class,()->cancelInvitation(old,invitation));
    }
}
