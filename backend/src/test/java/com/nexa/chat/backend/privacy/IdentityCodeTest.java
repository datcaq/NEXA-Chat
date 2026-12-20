package com.nexa.chat.backend.privacy;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
class IdentityCodeTest {
 @Test void domainAndEntropy() {
   var token=IdentityCodeController.opaque();
   assertNotEquals(token,IdentityCodeController.opaque());
   assertEquals(32,IdentityCodeController.digest(token).length);
   assertThrows(ContactsFailure.Problem.class,()->IdentityCodeController.digest(token.replace("identity","session")));
 }
}
