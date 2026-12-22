package com.nexa.chat.feature.calling;

/** Memory only. Times use elapsed realtime, never the device wall clock. */
public final class TurnLease {
    private final CallAdmission scope;
    private final long issued, expires;
    final String stun, turns, username, password;
    public TurnLease(CallAdmission admission,long issued,long expires,String stun,String turns,
                     String username,String password) {
        if(!admission.valid() || issued<0 || expires<=issued || expires-issued>90000
                || !stun.matches("stun:[a-zA-Z0-9.-]+(:[0-9]{1,5})?")
                || !turns.matches("turns:[a-zA-Z0-9.-]+(:[0-9]{1,5})?([?]transport=tcp)?")
                || username.isEmpty() || password.isEmpty()) throw new IllegalArgumentException("Invalid lease");
        this.scope=admission;this.issued=issued;this.expires=expires;
        this.stun=stun;this.turns=turns;this.username=username;this.password=password;
    }
    void requireCurrent(CallAdmission admission,long now) {
        if(scope!=admission || !scope.valid() || now<issued || now>=expires)
            throw new IllegalStateException("Retired lease");
    }
}
