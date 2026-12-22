package com.nexa.chat.feature.messaging.inbox;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.IOException;

public class PremiumInboxWireTest {
    @Test public void receiptRequiresExplicitServingCapability() throws IOException {
        String prefix = "{\"capabilities\":{\"inbox.v1\":true,\"read-cursor.v1\":true";
        assertFalse(PremiumInboxWire.capabilities(prefix + "}}").receipt);
        assertFalse(PremiumInboxWire.capabilities(prefix + ",\"read-receipt.v1\":false}}").receipt);
        assertTrue(PremiumInboxWire.capabilities(prefix + ",\"read-receipt.v1\":true}}").receipt);
    }

    static final String ROW = "{\"conversationId\":\"00000000-0000-4000-8000-000000000001\",\"type\":\"DIRECT\",\"title\":null,\"avatarRef\":null,\"visibleUpdatedAt\":\"2026-12-18T00:00:00Z\",\"revision\":\"1\",\"visibilityRevision\":\"2\",\"directAuthorityId\":\"00000000-0000-4000-8000-000000000002\",\"membershipPeriod\":null,\"lastVisibleMessage\":{\"id\":\"00000000-0000-4000-8000-000000000003\",\"sequence\":\"1\",\"own\":false,\"senderDisplayName\":null,\"kind\":\"TEXT\",\"excerpt\":\"Xin chào\"},\"unreadCount\":null,\"readThrough\":null}";
    static String page(String row) { return "{\"items\":["+row+"],\"nextCursor\":null,\"snapshotRevision\":\"14474011154664524427946373126085988481658748083205070504932198000989141204999\"}"; }
    @Test public void avatarRequiresExplicitNegotiationAndOpaqueReference() throws Exception {
        var row = com.google.gson.JsonParser.parseString(ROW).getAsJsonObject();
        String ref = "aB_-".repeat(16);
        row.addProperty("avatarRef", ref);
        invalid(page(row.toString()));
        assertEquals(ref, PremiumInboxWire.page(page(row.toString()),true).rows.get(0).avatarRef());
        for (String bad : new String[]{ref.substring(1), ref + "x", "https://example.invalid/"}) {
            row.addProperty("avatarRef",bad);
            assertThrows(IOException.class, () -> PremiumInboxWire.page(page(row.toString()),true));
        }
    }
    @Test public void closedServingShapesRejectExtraProperties() throws Exception {
        invalid(page(ROW).replace("\"items\"", "\"extra\":0,\"items\""));
        invalid(page(ROW.replace("\"title\"", "\"extra\":0,\"title\"")));
        invalid(page(ROW.replace("\"excerpt\"", "\"extra\":0,\"excerpt\"")));
    }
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
    @Test public void unifiedVoiceAndLocationKeepMixedInboxAndUnknownGroupProgress() throws Exception {
        for (String kind : java.util.List.of("VOICE", "LOCATION")) {
            var group = com.google.gson.JsonParser.parseString(ROW).getAsJsonObject();
            group.addProperty("type","GROUP");
            group.addProperty("conversationId","00000000-0000-4000-8000-000000000004");
            group.add("membershipPeriod",group.get("directAuthorityId"));
            group.add("directAuthorityId",com.google.gson.JsonNull.INSTANCE);
            group.addProperty("revision","23");
            var preview = group.getAsJsonObject("lastVisibleMessage");
            preview.addProperty("kind",kind);
            preview.addProperty("sequence","23");
            preview.addProperty("id","00000000-0000-4000-8000-000000000005");
            preview.add("excerpt",com.google.gson.JsonNull.INSTANCE);
            var result = PremiumInboxWire.page(page(ROW + "," + group));
            assertEquals(2,result.rows.size());
            assertEquals("Xin chào",result.rows.get(0).lastVisibleMessage().excerpt());
            var row = result.rows.get(1);
            assertEquals(PremiumInboxState.Type.GROUP,row.type());
            assertNull(row.unreadCount());
            assertNull(row.readThrough());
            assertEquals(kind,row.lastVisibleMessage().kind());
            assertEquals("23",row.lastVisibleMessage().sequence());
            assertNull(row.lastVisibleMessage().excerpt());
            assertNull(row.lastVisibleMessage().senderDisplayName());
            preview.addProperty("excerpt","undisclosed");
            invalid(page(group.toString()));
            preview.add("excerpt",com.google.gson.JsonNull.INSTANCE);
            preview.addProperty("senderDisplayName","undisclosed");
            invalid(page(group.toString()));
            preview.add("senderDisplayName",com.google.gson.JsonNull.INSTANCE);
            preview.addProperty("kind","UNRECOGNIZED");
            invalid(page(group.toString()));
        }
    }

    @Test public void preservesUnknownZeroAndPositiveProgressIndependently() throws Exception {
        var known = ROW.replace("\"unreadCount\":null", "\"unreadCount\":3");
        var row = PremiumInboxWire.page(page(known)).rows.get(0);
        assertEquals(Integer.valueOf(3), row.unreadCount());
        assertNull(row.readThrough());
        var state = new PremiumInboxState.Scope(java.util.UUID.randomUUID(),
                java.util.UUID.randomUUID(), java.util.UUID.randomUUID());
        var projection = new PremiumInboxState(state);
        projection.snapshot(state, "1", java.util.List.of(row));
        assertEquals(1, projection.rows(PremiumInboxState.Filter.UNREAD).size());
        var zero = PremiumInboxWire.page(page(known.replace("Count\":3", "Count\":0")
                .replace("Through\":null", "Through\":\"9223372036854775807\""))).rows.get(0);
        assertEquals(Integer.valueOf(0), zero.unreadCount());
        assertEquals("9223372036854775807", zero.readThrough());
        projection.snapshot(state, "2", java.util.List.of(zero));
        assertTrue(projection.rows(PremiumInboxState.Filter.UNREAD).isEmpty());
        invalid(page(ROW.replace("\"unreadCount\":null,", "")));
        invalid(page(ROW.replace(",\"readThrough\":null", "")));
        assertEquals(Integer.valueOf(Integer.MAX_VALUE),
                PremiumInboxWire.page(page(ROW.replace("Count\":null", "Count\":2147483647")))
                        .rows.get(0).unreadCount());
        for (String bad : java.util.List.of("-1", "1.0", "\"2\"", "2147483648", "true"))
            invalid(page(ROW.replace("Count\":null", "Count\":" + bad)));
        for (String bad : java.util.List.of("1", "\"0\"", "\"01\"", "\"9223372036854775808\""))
            invalid(page(ROW.replace("Through\":null", "Through\":" + bad)));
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
