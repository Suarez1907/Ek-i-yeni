package com.example.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class RequestCoalescerTest {

    private val coalescer = RequestCoalescer<String>(CoroutineScope(SupervisorJob() + Dispatchers.Default))

    @Test
    fun cancellingFirstCaller_doesNotCancelOthers() = runBlocking {
        val calls = AtomicInteger()
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val block: suspend () -> String = {
            calls.incrementAndGet()
            started.complete(Unit)
            gate.await()
            "ok"
        }
        val prefetch = launch(Dispatchers.Default) { coalescer.run("k", block = block) }
        withTimeout(5_000) { started.await() }
        // UNDISPATCHED: bekleyen, ön yükleme iptal edilmeden önce kesinlikle katılmış olur.
        val screen = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            coalescer.run("k", block = block)
        }
        prefetch.cancelAndJoin()
        gate.complete(Unit)

        assertEquals("ok", withTimeout(5_000) { screen.await() })
        assertEquals(1, calls.get())
    }

    @Test
    fun workIsCancelled_whenNobodyWaits() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val only = launch(Dispatchers.Default) {
            coalescer.run("k") {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
        }
        withTimeout(5_000) { started.await() }
        only.cancelAndJoin()

        withTimeout(5_000) { cancelled.await() }
        assertEquals("yeni", coalescer.run("k") { "yeni" })
    }

    @Test
    fun failure_reachesCallerAndIsNotRemembered() = runBlocking {
        val result = runCatching { coalescer.run("k") { error("x") } }
        assertTrue(result.exceptionOrNull() is IllegalStateException)
        assertEquals("ok", coalescer.run("k") { "ok" })
    }
}
