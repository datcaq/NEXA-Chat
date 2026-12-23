package com.nexa.chat.feature.messaging.realtime;

import java.util.UUID;
import okhttp3.*;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.Test;
import static org.junit.Assert.*;

public class DirectAdmissionHttpTest {
    private final UUID peer = UUID.randomUUID();
    private final UUID conversation = UUID.randomUUID(), grant = UUID.randomUUID();
    private final OkHttpClient client = new OkHttpClient.Builder().retryOnConnectionFailure(false).build();

    private String response(UUID returnedPeer) {
        return "{\"type\":\"DIRECT\",\"peerUserId\":\"" + returnedPeer + "\",\"id\":\""
                + conversation + "\",\"directAuthorityId\":\"" + grant + "\"}";
    }

    @Test public void acceptedFriendDoesNotGrantDirectAdmission() throws Exception {
        try (var server = new MockWebServer()) {
            UUID account = UUID.randomUUID(), invitation = UUID.randomUUID();
            UUID selected = com.nexa.chat.feature.contacts.AcceptedFriendFixture.accept(
                    server,client,account,invitation,peer);
            assertEquals(peer,selected);
            assertEquals("/api/v1/contacts/friend-requests/"+invitation+"/accept",server.takeRequest().getPath());
            assertEquals("/api/v1/contacts/friend-requests/incoming",server.takeRequest().getPath());
            assertEquals("/api/v1/contacts/friends",server.takeRequest().getPath());
            server.enqueue(new MockResponse().setResponseCode(404).setBody("{\"code\":\"NOT_FOUND\"}"));
            try (var res = client.newCall(DirectAdmissionHttp.open(server.url("/"),selected)).execute()) {
                assertEquals(404,res.code());
                assertNull(DirectAdmissionHttp.success(res));
            }
            var open = server.takeRequest();
            assertEquals("/api/v1/conversations/direct",open.getPath());
            assertEquals("{\"peerUserId\":\"" + peer + "\"}",open.getBody().readUtf8());
            assertEquals(4,server.getRequestCount());
        }
    }

    @Test public void missingAndConcealed404NeverTryAnotherPeer() throws Exception {
        try (var server = new MockWebServer()) {
            for (String error : new String[]{"", "{\"code\":\"NOT_FOUND\"}"}) {
                server.enqueue(new MockResponse().setResponseCode(404).setBody(error));
                try (var res = client.newCall(DirectAdmissionHttp.open(server.url("/"),peer)).execute()) {
                    assertEquals(404,res.code());
                    assertNull(DirectAdmissionHttp.success(res));
                }
                var request = server.takeRequest();
                assertEquals("POST",request.getMethod());
                assertEquals("/api/v1/conversations/direct",request.getPath());
                assertEquals("{\"peerUserId\":\"" + peer + "\"}",request.getBody().readUtf8());
            }
            assertEquals(2,server.getRequestCount());
        }
    }

    @Test public void wrongPeerMustNotReachRealtime() throws Exception {
        try (var server = new MockWebServer()) {
            server.enqueue(new MockResponse().setBody(response(UUID.randomUUID())));
            try (var res = client.newCall(DirectAdmissionHttp.open(server.url("/"),peer)).execute()) {
                String body = DirectAdmissionHttp.success(res);
                assertThrows(IllegalArgumentException.class, () -> new DirectAdmissionHttp(body,peer));
            }
            assertEquals(1,server.getRequestCount());
        }
    }

    @Test public void admittedPairIsFencedByEpochConversationAndGrant() {
        var opened = new DirectAdmissionHttp(response(peer),peer);
        UUID user = UUID.randomUUID(), epoch = UUID.randomUUID();
        var scope = new DirectChatScope(user,epoch,conversation,() -> true);
        assertNull(scope.admit(UUID.randomUUID(),grant));
        var admission = scope.admit(opened.id,opened.authority);
        assertTrue(admission.matches(scope,user,conversation,grant));
        assertFalse(admission.matches(scope,user,conversation,UUID.randomUUID()));
        assertFalse(scope.retire(user,UUID.randomUUID(),conversation,grant));
        assertTrue(scope.retire(user,epoch,conversation,grant));
        assertFalse(admission.accepts());
    }
}
