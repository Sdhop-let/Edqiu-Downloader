package com.ed.edqiu.downloader

import com.ed.edqiu.data.model.DownloadCancelledException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore

/** Cancellable coroutine permit held for one complete media transfer, never per fragment. */
internal class DownloadTransferPermit(maxActiveTransfers: Int) {
    init {
        require(maxActiveTransfers > 0)
    }

    private val semaphore = Semaphore(permits = maxActiveTransfers)

    suspend fun <T> withPermit(
        isCancelled: () -> Boolean = { false },
        block: suspend () -> T,
    ): T {
        while (true) {
            currentCoroutineContext().ensureActive()
            if (isCancelled()) throw DownloadCancelledException()
            if (semaphore.tryAcquire()) break
            delay(PERMIT_WAIT_CHECK_MS)
        }
        try {
            currentCoroutineContext().ensureActive()
            if (isCancelled()) throw DownloadCancelledException()
            return block()
        } finally {
            semaphore.release()
        }
    }

    private companion object {
        const val PERMIT_WAIT_CHECK_MS = 50L
    }
}

/** Shared app-process transfer limit for yt-dlp and direct/Range download entry points. */
internal object DownloadTransferGate {
    const val MAX_ACTIVE_MEDIA_DOWNLOADS = 2
    private val permit = DownloadTransferPermit(MAX_ACTIVE_MEDIA_DOWNLOADS)
    private val sessionTaskPattern = Regex("^(?:xinvox|tpapi|bgimg|bsky)_([^_]+)_\\d+$|^ytdlp_([^_]+)$")

    fun sessionIdForTaskId(taskId: String?): String? {
        val match = taskId?.let { sessionTaskPattern.matchEntire(it) } ?: return null
        val postId = match.groupValues[1].ifEmpty { match.groupValues[2] }
        return postId.takeIf { it.isNotBlank() }?.let { "session_$it" }
    }

    fun isCancellationRequested(
        taskId: String?,
        sessionId: String? = null,
        isCancelled: (String) -> Boolean,
    ): Boolean = taskId?.let(isCancelled) == true ||
        (sessionId ?: sessionIdForTaskId(taskId))?.let(isCancelled) == true

    suspend fun <T> withPermit(
        isCancelled: () -> Boolean = { false },
        block: suspend () -> T,
    ): T = permit.withPermit(isCancelled, block)
}
