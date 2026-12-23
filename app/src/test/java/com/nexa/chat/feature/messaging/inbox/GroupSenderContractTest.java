package com.nexa.chat.feature.messaging.inbox;

import static com.nexa.chat.feature.messaging.inbox.PremiumInboxWireTest.*;
import static org.junit.Assert.*;
import java.io.IOException;
import org.junit.Test;

public class GroupSenderContractTest {
    private static final String GROUP = ROW.replace("DIRECT","GROUP")
            .replace("directAuthorityId","temp").replace("membershipPeriod","directAuthorityId")
            .replace("temp","membershipPeriod");
    private static PremiumInboxWire.Capabilities caps(String flag) throws IOException {
        return PremiumInboxWire.capabilities("{\"capabilities\":{\"inbox.v1\":true," + flag + "}}");
    }
    private static final String ON = "\"group-inbox-sender.v1\":true";
    private static String named(String row, String value) {
        return page(row.replace("\"senderDisplayName\":null", "\"senderDisplayName\":" + value));
    }

    @Test public void nameIsDisplayOnlyForIncomingGroupWithLiteralV1() throws Exception {
        var name = "😀".repeat(120);
        var json = named(GROUP,"\"" + name + "\"");
        var preview = PremiumInboxWire.page(json,caps(ON)).rows.get(0).lastVisibleMessage();
        assertEquals(name,preview.senderDisplayName());
        assertFalse(preview.own());
        assertEquals("1",preview.sequence());
        assertThrows(IOException.class, () -> PremiumInboxWire.page(json));
        for (String flag : new String[]{ON.replace("true","false"),ON.replace("true","\"true\""),
                ON.replace("v1","v2"),ON.replace("true","null")}) {
            assertThrows(IOException.class, () -> PremiumInboxWire.page(json,caps(flag)));
            assertNull(PremiumInboxWire.page(page(GROUP),caps(flag)).rows.get(0).lastVisibleMessage().senderDisplayName());
        }
    }

    @Test public void rejectsUnapprovedDisclosureAndMalformedValues() throws Exception {
        var caps = caps(ON);
        for (String value : new String[]{"true","7","{}","\"\"","\"" + "x".repeat(121) + "\"","\"\\ud800\""}) {
            assertThrows(IOException.class, () -> PremiumInboxWire.page(named(GROUP,value),caps));
        }
        for (String row : new String[]{ROW, GROUP.replace("\"own\":false","\"own\":true")})
            assertThrows(IOException.class, () -> PremiumInboxWire.page(named(row,"\"An\""),caps));
        assertThrows(IOException.class, () -> PremiumInboxWire.page(page(GROUP.replace("\"senderDisplayName\":null,","")),caps));
        assertNull(PremiumInboxWire.page(page(ROW),caps).rows.get(0).lastVisibleMessage().senderDisplayName());
    }
}
