package com.ed.edqiu.downloader

import com.ed.edqiu.data.model.DownloadCancelledException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class DownloadTransferPermitTest {
    @Test fun activeTransfersNeverExceedTwoPermits() = runBlocking {
        val gate = DownloadTransferPermit(DownloadTransferGate.MAX_ACTIVE_MEDIA_DOWNLOADS)
        val entered = Channel<Int>(Channel.UNLIMITED)
        val release = CompletableDeferred<Unit>()
        val active = AtomicInteger()
        val peak = AtomicInteger()

        val jobs = (0 until 5).map { index ->
            async(start = CoroutineStart.UNDISPATCHED) {
                gate.withPermit {
                    val now = active.incrementAndGet()
                    peak.updateAndGet { previous -> maxOf(previous, now) }
                    try {
                        entered.send(index)
                        release.await()
                    } finally {
                        active.decrementAndGet()
                    }
                }
            }
        }

        withTimeout(1_000L) {
            entered.receive()
            entered.receive()
        }
        assertEquals(2, active.get())
        assertFalse(entered.tryReceive().isSuccess)

        release.complete(Unit)
        withTimeout(1_000L) { jobs.joinAll() }
        assertEquals(0, active.get())
        assertEquals(2, peak.get())
    }

    @Test fun cancellationWhileHoldingPermitReleasesItToWaitingTransfer() = runBlocking {
        val gate = DownloadTransferPermit(1)
        val activeStarted = CompletableDeferred<Unit>()
        val active = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withPermit {
                activeStarted.complete(Unit)
                awaitCancellation()
            }
        }
        activeStarted.await()

        val waitingStarted = CompletableDeferred<Unit>()
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withPermit { waitingStarted.complete(Unit) }
        }
        assertFalse(waitingStarted.isCompleted)

        active.cancelAndJoin()
        withTimeout(1_000L) { waitingStarted.await() }
        waiting.join()
        var reacquired = false
        gate.withPermit { reacquired = true }
        assertTrue(reacquired)
    }

    @Test fun taskCancellationWhileWaitingDoesNotStartOrLeakATransfer() = runBlocking {
        val gate = DownloadTransferPermit(1)
        val activeStarted = CompletableDeferred<Unit>()
        val active = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withPermit {
                activeStarted.complete(Unit)
                awaitCancellation()
            }
        }
        activeStarted.await()

        var cancellationRequested = false
        val waitingStarted = CompletableDeferred<Unit>()
        val waitingError = CompletableDeferred<Throwable>()
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                gate.withPermit(isCancelled = { cancellationRequested }) {
                    waitingStarted.complete(Unit)
                }
            } catch (error: Throwable) {
                waitingError.complete(error)
            }
        }
        assertFalse(waitingStarted.isCompleted)

        cancellationRequested = true
        val error = withTimeout(1_000L) { waitingError.await() }
        assertTrue(error is DownloadCancelledException)
        assertFalse(waitingStarted.isCompleted)
        waiting.join()

        active.cancelAndJoin()
        var reacquired = false
        gate.withPermit { reacquired = true }
        assertTrue(reacquired)
    }

    @Test fun sessionCancellationStopsAQueuedMediaTaskWithoutTaskToken() = runBlocking {
        val gate = DownloadTransferPermit(1)
        val taskId = "xinvox_123_1"
        val sessionId = DownloadTransferGate.sessionIdForTaskId(taskId)
        assertEquals("session_123", sessionId)

        val activeStarted = CompletableDeferred<Unit>()
        val active = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withPermit {
                activeStarted.complete(Unit)
                awaitCancellation()
            }
        }
        activeStarted.await()

        var sessionCancelled = false
        val waitingStarted = CompletableDeferred<Unit>()
        val waitingError = CompletableDeferred<Throwable>()
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                gate.withPermit(isCancelled = {
                    DownloadTransferGate.isCancellationRequested(taskId, sessionId) { id ->
                        id == "session_123" && sessionCancelled
                    }
                }) {
                    waitingStarted.complete(Unit)
                }
            } catch (error: Throwable) {
                waitingError.complete(error)
            }
        }
        assertFalse(waitingStarted.isCompleted)

        sessionCancelled = true
        val error = withTimeout(1_000L) { waitingError.await() }
        assertTrue(error is DownloadCancelledException)
        assertFalse(waitingStarted.isCompleted)
        waiting.join()

        active.cancelAndJoin()
        var reacquired = false
        gate.withPermit { reacquired = true }
        assertTrue(reacquired)
    }
}
