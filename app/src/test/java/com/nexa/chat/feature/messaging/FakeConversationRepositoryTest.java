package com.nexa.chat.feature.messaging;
import com.nexa.chat.feature.messaging.model.*;
import com.nexa.chat.feature.messaging.repository.ChatFailure;
import com.nexa.chat.feature.messaging.repository.FakeConversationRepository;
import com.nexa.chat.feature.messaging.repository.FakeConversationRepository.DirectIdentityRegistry;
import org.junit.Test;

import java.util.Collections;
import java.util.concurrent.*;
import static org.junit.Assert.*;
public class FakeConversationRepositoryTest {
    @Test public void repeatOpenRetainsOneLocalRow() {
        FakeConversationRepository account = new FakeConversationRepository("A");
        Conversation first = account.openDirect("B").toCompletableFuture().join();
        Conversation again = account.openDirect("B").toCompletableFuture().join();

        assertEquals(first.getId(), again.getId());
        assertEquals(Collections.singletonList(first),
                account.listConversations().toCompletableFuture().join());
    }

    @Test public void defaultConstructorsKeepIndependentIdentityScopes() {
        FakeConversationRepository left = new FakeConversationRepository("A");
        FakeConversationRepository right = new FakeConversationRepository("B");

        assertNotEquals(left.openDirect("B").toCompletableFuture().join().getId(),
                right.openDirect("A").toCompletableFuture().join().getId());
    }

    @Test public void sharedRegistryGivesReverseOpensOneIdAndAccountSpecificRows() {
        DirectIdentityRegistry registry = new DirectIdentityRegistry();
        FakeConversationRepository alice = new FakeConversationRepository("Alice", registry);
        FakeConversationRepository bob = new FakeConversationRepository("Bob", registry);

        Conversation fromAlice = alice.openDirect("Bob").toCompletableFuture().join();
        Conversation fromBob = bob.openDirect("Alice").toCompletableFuture().join();

        assertEquals(fromAlice.getId(), fromBob.getId());
        assertNotSame(fromAlice, fromBob);
        assertEquals("Bob", fromAlice.getTitle());
        assertEquals("Alice", fromBob.getTitle());
        assertEquals(Collections.singletonList(fromAlice), alice.listConversations().toCompletableFuture().join());
        assertEquals(Collections.singletonList(fromBob), bob.listConversations().toCompletableFuture().join());
    }

    @Test public void distinctPairsStayDistinctWithAmbiguousDelimitersAndEqualHashes() {
        DirectIdentityRegistry registry = new DirectIdentityRegistry();
        FakeConversationRepository a = new FakeConversationRepository("a", registry);
        FakeConversationRepository aWithDelimiter = new FakeConversationRepository("a:b", registry);

        assertNotEquals(a.openDirect("b:c").toCompletableFuture().join().getId(),
                aWithDelimiter.openDirect("c").toCompletableFuture().join().getId());
        assertEquals("Aa".hashCode(), "BB".hashCode());
        assertNotEquals(a.openDirect("Aa").toCompletableFuture().join().getId(),
                a.openDirect("BB").toCompletableFuture().join().getId());
    }

    @Test public void concurrentReverseOpensRetainOneRowPerAccount() throws Exception {
        DirectIdentityRegistry registry = new DirectIdentityRegistry();
        FakeConversationRepository alice = new FakeConversationRepository("Alice", registry);
        FakeConversationRepository bob = new FakeConversationRepository("Bob", registry);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Conversation> left = workers.submit(() -> openTogether(alice, "Bob", ready, start));
            Future<Conversation> right = workers.submit(() -> openTogether(bob, "Alice", ready, start));
            assertTrue("Both workers must be ready", ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            Conversation fromAlice = left.get(5, TimeUnit.SECONDS);
            Conversation fromBob = right.get(5, TimeUnit.SECONDS);
            assertEquals(fromAlice.getId(), fromBob.getId());
            assertEquals(Collections.singletonList(fromAlice), alice.listConversations().toCompletableFuture().join());
            assertEquals(Collections.singletonList(fromBob), bob.listConversations().toCompletableFuture().join());
        } finally {
            start.countDown();
            workers.shutdownNow();
            assertTrue("Workers must terminate", workers.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    private static Conversation openTogether(FakeConversationRepository account, String peer,
                                             CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        assertTrue("Start signal must arrive", start.await(5, TimeUnit.SECONDS));
        return account.openDirect(peer).toCompletableFuture().get(5, TimeUnit.SECONDS);
    }

    @Test public void sharedIdentityDoesNotShareHistoryOrOutbox() {
        DirectIdentityRegistry registry = new DirectIdentityRegistry();
        FakeConversationRepository alice = new FakeConversationRepository("Alice", registry);
        FakeConversationRepository bob = new FakeConversationRepository("Bob", registry);
        Conversation fromAlice = alice.openDirect("Bob").toCompletableFuture().join();
        Conversation fromBob = bob.openDirect("Alice").toCompletableFuture().join();
        String id = fromAlice.getId();
        assertEquals(id, fromBob.getId());
        Message aliceMessage = new Message("client-id", id, "Alice", MessageType.TEXT, "Alice text");
        Message bobMessage = new Message("client-id", id, "Bob", MessageType.TEXT, "Bob text");

        alice.send(aliceMessage).toCompletableFuture().join();

        assertTrue(bob.listMessages(id).toCompletableFuture().join().isEmpty());
        assertTrue(bob.listOutbox(id).toCompletableFuture().join().isEmpty());
        CompletionException rejected = assertThrows(CompletionException.class,
                () -> bob.send(aliceMessage).toCompletableFuture().join());
        assertEquals(ChatFailure.Code.FORBIDDEN, ((ChatFailure) rejected.getCause()).getCode());

        bob.send(bobMessage).toCompletableFuture().join();

        assertEquals(aliceMessage, alice.listMessages(id).toCompletableFuture().join().get(0).getMessage());
        assertEquals(bobMessage, bob.listMessages(id).toCompletableFuture().join().get(0).getMessage());
        assertEquals(1, alice.listMessages(id).toCompletableFuture().join().size());
        assertEquals(1, bob.listMessages(id).toCompletableFuture().join().size());
        assertEquals(aliceMessage, alice.listOutbox(id).toCompletableFuture().join().get(0).getMessage());
        assertEquals(bobMessage, bob.listOutbox(id).toCompletableFuture().join().get(0).getMessage());
        assertEquals(1, alice.listOutbox(id).toCompletableFuture().join().size());
        assertEquals(1, bob.listOutbox(id).toCompletableFuture().join().size());
        assertEquals("Bob", fromAlice.getTitle());
        assertEquals("Alice", fromBob.getTitle());
    }

    @Test public void explicitlySeparateRegistriesStayIndependent() {
        FakeConversationRepository alice = new FakeConversationRepository("Alice", new DirectIdentityRegistry());
        FakeConversationRepository bob = new FakeConversationRepository("Bob", new DirectIdentityRegistry());

        assertNotEquals(alice.openDirect("Bob").toCompletableFuture().join().getId(),
                bob.openDirect("Alice").toCompletableFuture().join().getId());
    }

    @Test public void retryAndPagesKeepOneLogicalMessage() {
        FakeConversationRepository r = new FakeConversationRepository("user");
        String c = r.openDirect("peer").toCompletableFuture().join().getId();
        assertEquals(c, r.openDirect("peer").toCompletableFuture().join().getId());
        Message first = new Message("1", c, "user", MessageType.TEXT, "hello");
        r.setFailure(FakeConversationRepository.Failure.OFFLINE);
        assertEquals(OutboxState.PENDING, r.send(first).toCompletableFuture().join().getState());
        r.setFailure(FakeConversationRepository.Failure.NONE);
        r.send(first).toCompletableFuture().join();
        r.send(first).toCompletableFuture().join();
        r.send(new Message("2", c, "user", MessageType.TEXT, "next")).toCompletableFuture().join();
        assertEquals(2, r.listMessages(c).toCompletableFuture().join().size());
        assertEquals(2, r.page(c, Long.MAX_VALUE, 1).toCompletableFuture().join().get(0).getServerSequence());
        assertEquals(1, r.page(c, 2, 1).toCompletableFuture().join().get(0).getServerSequence());
        try {
            r.send(new Message("1", c, "user", MessageType.TEXT, "changed")).toCompletableFuture().join();
            fail("Payload replay must fail");
        } catch (java.util.concurrent.CompletionException expected) { }
    }
}
