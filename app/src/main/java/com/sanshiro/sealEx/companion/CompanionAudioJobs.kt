package com.sanshiro.sealEx.companion

import java.io.Closeable
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** One process-wide slot. All state is protected by this monitor; acquisition never holds it. */
internal class CompanionAudioJobs(
    private val directory: File,
    private val acquire: (String, String, OutputStream, AcquisitionCancellation, (Long, Long?) -> Unit) -> Long,
    private val retentionMs: Long = 120_000L,
) : Closeable {
    companion object {
        const val MISSING = 0L
        const val RUNNING = 1L
        const val READY = 2L
        const val FAILED = 3L
        const val CANCELLING = 4L
    }

    private class Job(val owner: Int, val id: String, val file: File) {
        val cancellation = AcquisitionCancellation()
        var state = RUNNING
        var bytes = 0L
        var total = -1L
        var failure = 0
        var expiry: ScheduledFuture<*>? = null
    }

    private val worker = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
    private var current: Job? = null
    private var closed = false

    init {
        require(retentionMs > 0)
        check(directory.isDirectory || directory.mkdirs()) { "Audio storage unavailable" }
        val stale = requireNotNull(directory.listFiles()) { "Audio storage unavailable" }
        check(stale.all { it.isFile && it.delete() }) { "Audio cleanup failed" }
    }

    @Synchronized fun start(owner: Int, source: String, url: String): String {
        check(!closed && current == null) { "Audio slot unavailable" }
        require(AuthorizedSourcePolicy.parse(source, url) != null) { "Unsupported source" }
        val file = File.createTempFile("audio-", ".part", directory)
        val job = Job(owner, UUID.randomUUID().toString(), file)
        current = job
        try {
            worker.execute { runJob(job, source, url) }
        } catch (_: Exception) {
            clear(job)
            error("Audio worker unavailable")
        }
        return job.id
    }

    private fun runJob(job: Job, source: String, url: String) {
        val result = runCatching {
            job.cancellation.check()
            job.file.outputStream().use { output ->
                acquire(source, url, output, job.cancellation) { bytes, total ->
                    synchronized(this) {
                        if (current === job && job.state == RUNNING) {
                            job.bytes = bytes
                            job.total = total ?: -1L
                        }
                    }
                }
            }.also {
                job.cancellation.check()
                check(it in 1..MAX_APPROVED_AUDIO_BYTES && job.file.length() == it)
            }
        }
        synchronized(this) {
            if (current !== job) return
            if (closed || job.state == CANCELLING) {
                clear(job)
                return
            }
            if (result.isSuccess) {
                job.bytes = result.getOrThrow()
                job.total = job.bytes
                job.state = READY
            } else {
                // Do not log URL, network exceptions or user content.
                job.file.delete()
                job.failure = when (val error = result.exceptionOrNull()) {
                    is AudioSourceHttpFailure -> error.status.takeIf { it in 100..599 } ?: 1
                    is java.net.UnknownHostException -> 2
                    is java.net.SocketTimeoutException -> 3
                    is javax.net.ssl.SSLException -> 4
                    is java.io.IOException -> 5
                    else -> 1
                }
                job.state = FAILED
            }
            job.expiry = worker.schedule({
                synchronized(this) { if (current === job) clear(job) }
            }, retentionMs, TimeUnit.MILLISECONDS)
        }
    }

    @Synchronized fun status(owner: Int, id: String): LongArray {
        val job = matching(owner, id) ?: return longArrayOf(MISSING, 0, -1)
        return longArrayOf(job.state, job.bytes, job.total)
    }

    @Synchronized fun failureCode(owner: Int, id: String): Int =
        matching(owner, id)?.takeIf { it.state == FAILED }?.failure ?: 0

    /** Open one read-only handle, unlink the result and release the slot.
     * The receiving process owns the open descriptor; unlinking cannot revoke it.
     */
    @Synchronized fun <T : Closeable> take(owner: Int, id: String, open: (File) -> T): T? {
        val job = matching(owner, id) ?: return null
        if (job.state != READY) return null
        val handle = open(job.file)
        if (!job.file.delete()) {
            handle.close()
            error("Audio cleanup failed")
        }
        clear(job)
        return handle
    }

    @Synchronized fun cancel(owner: Int, id: String) {
        matching(owner, id)?.let(::cancelJob)
    }

    @Synchronized fun cancelCurrent() {
        current?.let(::cancelJob)
    }

    private fun matching(owner: Int, id: String): Job? =
        current?.takeIf { it.owner == owner && it.id == id }

    private fun cancelJob(job: Job) {
        if (job.state == RUNNING || job.state == CANCELLING) {
            job.state = CANCELLING
            job.cancellation.cancel()
        } else clear(job)
    }

    private fun clear(job: Job) {
        job.expiry?.cancel(false)
        if (job.file.exists() && !job.file.delete()) {
            // Keep the slot occupied rather than accumulate undeletable files.
            job.state = FAILED
            return
        }
        if (current === job) current = null
    }

    @Synchronized override fun close() {
        closed = true
        cancelCurrent()
        worker.shutdown()
    }
}
