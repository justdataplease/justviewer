package com.justdataplease.justviewer.music

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * A native metadata extractor can ignore interrupts, even for a cancelled coroutine.
 * Stop waiting at the deadline and bound those calls independently of playback and Dispatchers.IO.
 */
internal class TagReader(private val timeoutMs: Long = 8_000L) {
    private val slots = Semaphore(2)
    private val workers = ThreadPoolExecutor(0, 3, 10, TimeUnit.SECONDS, SynchronousQueue()) { task ->
        Thread(task, "Music tags").apply { isDaemon = true }
    }

    suspend fun read(extract: (active: () -> Boolean) -> Tags?): Tags? = slots.withPermit {
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { result ->
                try {
                    val task = workers.submit {
                        val tags = try {
                            extract { result.isActive }
                        } catch (_: Exception) {
                            null
                        }
                        result.resume(tags)
                    }
                    result.invokeOnCancellation { task.cancel(true) }
                } catch (_: RejectedExecutionException) {
                    // All workers still in native calls. Keep the filename and let playback read the tags.
                    result.resume(null)
                }
            }
        }
    }
}
