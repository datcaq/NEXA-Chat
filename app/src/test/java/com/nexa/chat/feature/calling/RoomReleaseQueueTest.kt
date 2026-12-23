package com.nexa.chat.feature.calling

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class RoomReleaseQueueTest {
    @Test(timeout = 5000)
    fun slowReleaseDoesNotBlockCallerOrAllowNextRoom() = runBlocking {
        val queue = RoomReleaseQueue()
        val start = CompletableDeferred<Thread>()
        val finish = CompletableDeferred<Unit>()
        val task = queue.enqueue {
            start.complete(Thread.currentThread())
            finish.await()
        }
        try {
            assertNotSame(Thread.currentThread(), start.await())
            val next = async(start = CoroutineStart.UNDISPATCHED) { queue.awaitIdle() }
            assertFalse(next.isCompleted)
            assertFalse(task.isCompleted)
            finish.complete(Unit)
            next.await()
            assertTrue(task.isCompleted)
        } finally {
            finish.complete(Unit)
        }
    }

    @Test(timeout = 5000)
    fun cancellationOfDetachedWaiterDoesNotCancelOrOverlapCleanup() = runBlocking {
        val queue = RoomReleaseQueue()
        val gate = CompletableDeferred<Unit>()
        val order = mutableListOf<Int>()
        val first = queue.enqueue { gate.await(); order.add(1) }
        val waiter = launch(start = CoroutineStart.UNDISPATCHED) { queue.awaitIdle() }
        waiter.cancelAndJoin()
        val second = queue.enqueue { order.add(2) }
        assertFalse(first.isCancelled)
        assertFalse(second.isCompleted)
        gate.complete(Unit)
        queue.awaitIdle()
        assertEquals(listOf(1, 2), order)
    }

    @Test(timeout = 5000)
    fun newReleaseDuringWaitExtendsBarrier() = runBlocking {
        val queue = RoomReleaseQueue()
        val one = CompletableDeferred<Unit>()
        val two = CompletableDeferred<Unit>()
        val first = queue.enqueue { one.await() }
        val waiter = async(start = CoroutineStart.UNDISPATCHED) { queue.awaitIdle() }
        queue.enqueue { two.await() }
        one.complete(Unit)
        first.await()
        yield()
        assertFalse(waiter.isCompleted)
        two.complete(Unit)
        waiter.await()
    }
}
