package com.nexa.chat.feature.calling;

import com.google.gson.JsonObject;
import java.util.UUID;
import org.junit.Test;
import static org.junit.Assert.*;

public class GroupInvitationTest {
    private final UUID call = UUID.randomUUID();

    private JsonObject response() {
        JsonObject row = new JsonObject();
        row.addProperty("callId", call.toString());
        row.addProperty("mode", "VIDEO");
        row.addProperty("state", "RINGING");
        row.addProperty("revision", 1);
        return row;
    }

    @Test public void readsVisibleCallWithoutInferringAdmission() {
        JsonObject row = response();
        var invitation = new GroupSfuHttp.Invitation(row);
        assertEquals(call, invitation.call);
        assertEquals(GroupSfuHttp.Mode.VIDEO, invitation.mode);
        assertEquals("RINGING", invitation.state);
        row.addProperty("state", "ACCEPTED");
        row.addProperty("revision", 2);
        assertEquals(2, new GroupSfuHttp.Invitation(row).revision);
    }

    @Test public void rejectsTerminalMalformedOrExtendedResponses() {
        JsonObject row = response();
        row.addProperty("state", "ENDED");
        assertThrows(IllegalArgumentException.class, () -> new GroupSfuHttp.Invitation(row));
        row.addProperty("state", "RINGING");
        row.addProperty("revision", 0);
        assertThrows(IllegalArgumentException.class, () -> new GroupSfuHttp.Invitation(row));
        row.addProperty("revision", "1");
        assertThrows(IllegalArgumentException.class, () -> new GroupSfuHttp.Invitation(row));
        row.addProperty("revision", 1);
        row.addProperty("extra", true);
        assertThrows(IllegalArgumentException.class, () -> new GroupSfuHttp.Invitation(row));
    }
}
