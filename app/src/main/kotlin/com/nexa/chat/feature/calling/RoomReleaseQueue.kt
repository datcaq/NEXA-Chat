package com.nexa.chat.feature.calling

import kotlinx.coroutines.*

/** Process-wide ordering across foreground bindings, independent of a detached Activity. */
internal class RoomReleaseQueue {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var tail: Deferred<Unit>? = null

    @Synchronized
    fun enqueue(release: suspend () -> Unit): Deferred<Unit> {
        val prior = tail
        return worker.async {
            prior?.join()
            release()
        }.also { task ->
            tail = task
            task.invokeOnCompletion { error ->
                if (error != null) android.util.Log.e("GroupHost", "Room release failed: " + error.javaClass.simpleName)
            }
        }
    }

    suspend fun awaitIdle() {
        do {
            val observed = tail
            observed?.await()
        } while (observed !== tail)
    }
}
