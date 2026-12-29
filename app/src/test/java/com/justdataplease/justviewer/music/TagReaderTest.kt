package com.justdataplease.justviewer.music

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TagReaderTest {
    @Test fun stuckExtractorDoesNotBlockAnotherTrackOrDelayTheFolder() = runBlocking {
        val reader = TagReader(timeoutMs = 500)
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        try {
            withTimeout(3_000) {
                val stuck = async {
                    reader.read {
                        entered.complete(Unit)
                        // Model a native read that ignores interrupt until the service responds.
                        while (release.count > 0) {
                            try { release.await() } catch (_: InterruptedException) { }
                        }
                        Tags("Too late")
                    }
                }
                entered.await()
                assertEquals(Tags("Ready"), reader.read { Tags("Ready") })
                assertNull(stuck.await())
                assertEquals(Tags("Next"), reader.read { Tags("Next") })
            }
        } finally {
            release.countDown()
        }
    }

    @Test fun leavingFolderCancelsTheReadAndFailuresFallBackToFilename() = runBlocking {
        val reader = TagReader()
        val entered = CompletableDeferred<Unit>()
        val stopped = CountDownLatch(1)
        val pending = async {
            reader.read { active ->
                entered.complete(Unit)
                try {
                    Thread.sleep(5_000)
                } finally {
                    if (!active()) stopped.countDown()
                }
                Tags("Old folder")
            }
        }
        withTimeout(2_000) {
            entered.await()
            pending.cancelAndJoin()
            assertTrue(stopped.await(1, TimeUnit.SECONDS))
            assertNull(reader.read { throw IOException("Bad metadata") })
            assertEquals(Tags("New folder"), reader.read { Tags("New folder") })
        }
    }
}
