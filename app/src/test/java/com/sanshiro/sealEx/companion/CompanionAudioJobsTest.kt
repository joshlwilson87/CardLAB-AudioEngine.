package com.sanshiro.sealEx.companion

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CompanionAudioJobsTest {
    @get:Rule val folder = TemporaryFolder()
    private val url = "https://archive.org/download/item/recording.mp3"

    private fun await(jobs: CompanionAudioJobs, id: String, state: Long) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (System.nanoTime() < until && jobs.status(7, id)[0] != state) Thread.sleep(10)
        assertEquals(state, jobs.status(7, id)[0])
    }

    @Test fun ownershipSingleSlotAndOneShotTransfer() {
        val directory = folder.newFolder()
        val entered = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        CompanionAudioJobs(directory, { _, _, out, _, progress ->
            entered.countDown()
            check(proceed.await(3, TimeUnit.SECONDS))
            out.write(byteArrayOf(1, 2, 3))
            progress(3, 3)
            3L
        }).use { jobs ->
            val id = jobs.start(7, "archive", url)
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            assertEquals(CompanionAudioJobs.MISSING, jobs.status(8, id)[0])
            assertNull(jobs.take(7, id, File::inputStream))
            assertTrue(runCatching { jobs.start(7, "archive", url) }.isFailure)
            jobs.cancel(8, id)
            proceed.countDown()
            await(jobs, id, CompanionAudioJobs.READY)
            assertNull(jobs.take(8, id, File::inputStream))
            assertArrayEquals(byteArrayOf(1, 2, 3), jobs.take(7, id, File::inputStream)!!.use { it.readBytes() })
            assertNull(jobs.take(7, id, File::inputStream))
            assertEquals(0, directory.listFiles()!!.size)
        }
    }

    @Test fun failureAndCancellationDiscardPartialFiles() {
        val directory = folder.newFolder()
        val entered = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        CompanionAudioJobs(directory, { _, _, out, cancellation, _ ->
            out.write(1)
            entered.countDown()
            check(proceed.await(3, TimeUnit.SECONDS))
            cancellation.check()
            error("test failure")
        }).use { jobs ->
            val id = jobs.start(7, "archive", url)
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            jobs.cancel(7, id)
            assertTrue(runCatching { jobs.start(7, "archive", url) }.isFailure)
            proceed.countDown()
            await(jobs, id, CompanionAudioJobs.MISSING)
            assertEquals(0, directory.listFiles()!!.size)
            val next = jobs.start(7, "archive", url)
            await(jobs, next, CompanionAudioJobs.FAILED)
            assertEquals(0, directory.listFiles()!!.size)
            assertNull(jobs.take(7, next, File::inputStream))
            jobs.cancel(7, next)
            assertEquals(CompanionAudioJobs.MISSING, jobs.status(7, next)[0])
        }
    }

    @Test fun failureCodeIsNumericAndOwnerScoped() {
        CompanionAudioJobs(folder.newFolder(), { _, _, _, _, _ -> throw AudioSourceHttpFailure(403) }).use { jobs ->
            val id = jobs.start(7, "archive", url)
            await(jobs, id, CompanionAudioJobs.FAILED)
            assertEquals(403, jobs.failureCode(7, id))
            assertEquals(0, jobs.failureCode(8, id))
            assertEquals(0, jobs.failureCode(7, "wrong"))
        }
    }

    @Test fun staleFilesAndExpiredResultsAreRemoved() {
        val directory = folder.newFolder()
        File(directory, "stale.part").writeText("old")
        CompanionAudioJobs(directory, { _, _, out, _, _ -> out.write(1); 1L }, retentionMs = 100).use { jobs ->
            assertEquals(0, directory.listFiles()!!.size)
            val id = jobs.start(7, "archive", url)
            await(jobs, id, CompanionAudioJobs.MISSING)
            assertEquals(0, directory.listFiles()!!.size)
        }
    }
}
