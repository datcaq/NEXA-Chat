package com.nexa.chat.feature.messaging.realtime;

import com.google.gson.JsonObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class DirectMetadataTest {
    @Test public void onlyKnownTypedEnvelopesWithoutContentAreMetadata() {
        var message = new JsonObject();
        for (String type : new String[]{"VOICE","LOCATION","MEDIA"}) {
            message.addProperty("type",type);
            assertTrue(DirectChatViewModel.metadataOnly(message));
        }
        message.add("attachments",new com.google.gson.JsonArray());
        assertFalse(DirectChatViewModel.metadataOnly(message));
        message.remove("attachments");
        message.addProperty("type","TEXT");
        assertFalse(DirectChatViewModel.metadataOnly(message));
        message.addProperty("type","UNKNOWN");
        assertFalse(DirectChatViewModel.metadataOnly(message));
    }
}
