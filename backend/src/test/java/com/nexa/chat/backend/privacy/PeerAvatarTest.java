package com.nexa.chat.backend.privacy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PeerAvatarTest {
  @Test void currentGrantAndViewerBoundOpaqueReference() {
    var image=UUID.randomUUID();
    var viewer=UUID.randomUUID();
    var grant=UUID.randomUUID();
    var ref=PeerAvatar.token(image,viewer,grant,5);
    assertEquals(image,PeerAvatar.locator(ref));
    assertEquals(ref,PeerAvatar.token(image,viewer,grant,5));
    assertNotEquals(ref,PeerAvatar.token(image,viewer,grant,6));
    assertNotEquals(ref,PeerAvatar.token(image,UUID.randomUUID(),grant,5));
    assertNotEquals(ref,PeerAvatar.token(image,viewer,UUID.randomUUID(),5));
    assertFalse(ref.contains(viewer.toString()));
    assertThrows(ContactsFailure.Problem.class,()->PeerAvatar.locator(ref+"a"));
    assertFalse(PeerAvatar.optedIn());
  }
}
