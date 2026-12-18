package com.nexa.chat.feature.messaging.inbox;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.IOException;

public class PremiumInboxWireTest {
    static final String ROW = "{\"conversationId\":\"00000000-0000-4000-8000-000000000001\",\"type\":\"DIRECT\",\"title\":null,\"avatarRef\":null,\"visibleUpdatedAt\":\"2026-12-18T00:00:00Z\",\"revision\":\"1\",\"visibilityRevision\":\"2\",\"directAuthorityId\":\"00000000-0000-4000-8000-000000000002\",\"membershipPeriod\":null,\"lastVisibleMessage\":{\"id\":\"00000000-0000-4000-8000-000000000003\",\"sequence\":\"1\",\"own\":false,\"senderDisplayName\":null,\"kind\":\"TEXT\",\"excerpt\":\"Xin chào\"},\"unreadCount\":null,\"readThrough\":null}";
    static String page(String row) { return "{\"items\":["+row+"],\"nextCursor\":null,\"snapshotRevision\":\"14474011154664524427946373126085988481658748083205070504932198000989141204999\"}"; }
    private static void invalid(String wire) throws Exception {
        try { PremiumInboxWire.page(wire); fail("Invalid V3.1 response accepted"); }
        catch (IOException expected) { }
    }
    @Test public void parsesValidNullableTitleAndHmacRevision() throws Exception {
        PremiumInboxWire.Page p = PremiumInboxWire.page(page(ROW));
        assertEquals(1,p.rows.size());
        assertNull(p.rows.get(0).title());
        assertNull(p.rows.get(0).unreadCount());
        assertEquals("Xin chào",p.rows.get(0).lastVisibleMessage().excerpt());
        assertEquals("14474011154664524427946373126085988481658748083205070504932198000989141204999",p.revision);
    }
    @Test public void rejectsReadCountUntilBackendSupportsIt() throws Exception {
        invalid(page(ROW.replace("\"unreadCount\":null", "\"unreadCount\":0")));
        invalid(page(ROW.replace("\"readThrough\":null", "\"readThrough\":\"0\"")));
    }
    @Test public void rejectsMissingDisclosureFieldsAndIncorrectLineage() throws Exception {
        invalid(page(ROW.replace("\"title\":null,", "")));
        invalid(page(ROW.replace("\"directAuthorityId\":\"00000000-0000-4000-8000-000000000002\"", "\"directAuthorityId\":null")));
        invalid(page(ROW.replace("\"avatarRef\":null", "\"avatarRef\":\"secret\"")));
    }
    @Test public void capabilityRequiresExplicitTrue() throws Exception {
        assertTrue(PremiumInboxWire.inboxCapability("{\"capabilities\":{\"inbox.v1\":true}}"));
        assertFalse(PremiumInboxWire.inboxCapability("{\"capabilities\":{\"inbox.v1\":false}}"));
        assertFalse(PremiumInboxWire.inboxCapability("{\"capabilities\":{}}"));
    }
    @Test public void rejectsMalformedCapabilitiesAndPreview() throws Exception {
        assertFalse(PremiumInboxWire.inboxCapability("{}"));
        assertThrows(IOException.class, () -> PremiumInboxWire.inboxCapability(
                "{\"capabilities\":{\"inbox.v1\":\"true\"}}"));
        invalid(page(ROW.replace("\"TEXT\"", "\"FILE\"")));
        invalid(page(ROW.replace("\"senderDisplayName\":null", "\"senderDisplayName\":\"private\"")));
        invalid(page(ROW.replace("\"sequence\":\"1\"", "\"sequence\":\"01\"")));
    }
    @Test public void preventsDuplicateAndNumericCursor() throws Exception {
        invalid(page(ROW+","+ROW));
        invalid(page(ROW).replace("\"nextCursor\":null", "\"nextCursor\":123"));
    }
}
