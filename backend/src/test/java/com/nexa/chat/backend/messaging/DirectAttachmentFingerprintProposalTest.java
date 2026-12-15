package com.nexa.chat.backend.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

class DirectAttachmentFingerprintProposalTest {
  private static final ObjectMapper JSON = new ObjectMapper();

  @Test
  void matchesPublishedVectorsForBodyAndAttachmentOrdering() throws Exception {
    var a = List.of(id(5), "a".repeat(64));
    var b = List.of(id(6), "b".repeat(64));
    assertEquals("adfcdbbe10d1d322c7036c32d63fabe66517fd791fe5c8643bf56250a8d2eb83",
        fingerprint("", List.of(a, b)));
    assertEquals("ed13a9c397df03545744bdd454d4d122c6068a7961714c46b67aff1ee423c8f0",
        fingerprint("", List.of(b, a)));
    assertEquals("efd160823709f806445e9f6581d4dab0ac9db4e323a7ba7035d03b02532613b1",
        fingerprint("Hello", List.of(a, b)));
  }

  private static String fingerprint(String body, List<List<String>> attachments) throws Exception {
    byte[] encoded = JSON.writeValueAsBytes(List.of("nexa-direct-media-r1",
        id(1), id(2), id(3), id(4), "MEDIA", body, attachments));
    var items=attachments.stream().map(pair->new MediaSettlement.Item(java.util.UUID.fromString(pair.getFirst()),
        "example.pdf","application/pdf",1,pair.getLast(),"DOCUMENT")).toList();
    var operation=new DirectMessagingService.Send(java.util.UUID.fromString(id(2)),java.util.UUID.fromString(id(4)),
        java.util.UUID.fromString(id(3)),body,items.stream().map(MediaSettlement.Item::attachmentId).toList());
    String actual=MediaSettlement.fingerprint(java.util.UUID.fromString(id(1)),operation,items);
    assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(encoded)),actual);
    return actual;
  }

  private static String id(int finalDigit) {
    return "00000000-0000-4000-8000-00000000000" + finalDigit;
  }
}
