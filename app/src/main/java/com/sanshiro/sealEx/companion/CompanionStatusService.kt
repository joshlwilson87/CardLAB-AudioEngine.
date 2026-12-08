package com.sanshiro.sealEx.companion

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.cardlab.audioengine.ICompanionStatus

/** Every Binder operation authenticates the caller, including passed Binder handles. */
class CompanionStatusService : Service() {
    companion object {
        private var processJobs: CompanionAudioJobs? = null
    }

    private fun jobs(): CompanionAudioJobs = synchronized(CompanionStatusService::class.java) {
        processJobs ?: CompanionAudioJobs(
            noBackupFilesDir.resolve("companion-audio-jobs"),
            AuthorizedDirectAudio()::acquire,
        ).also { processJobs = it }
    }

    private fun enforceCaller(): Int {
        enforceCallingPermission("$packageName.permission.IMPORT_AUDIO", "Companion permission required")
        val uid = Binder.getCallingUid()
        val packages = packageManager.getPackagesForUid(uid)?.toSet().orEmpty()
        if (packages != setOf("com.cardlab.android") ||
            packageManager.checkSignatures(uid, applicationInfo.uid) != PackageManager.SIGNATURE_MATCH
        ) {
            throw SecurityException("Untrusted companion caller")
        }
        return uid
    }

    private val endpoint = object : ICompanionStatus.Stub() {
        override fun protocolVersion(): Int {
            enforceCaller()
            return 2
        }

        override fun supportsAudioImport(): Boolean {
            enforceCaller()
            return true
        }

        override fun startAuthorizedAudio(source: String, url: String): String {
            val uid = enforceCaller()
            return jobs().start(uid, source, url)
        }

        override fun audioStatus(jobId: String): LongArray {
            val uid = enforceCaller()
            return jobs().status(uid, jobId)
        }

        override fun takeAudio(jobId: String): ParcelFileDescriptor? {
            val uid = enforceCaller()
            return jobs().take(uid, jobId) { ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }
        }

        override fun supportsDirectAudio(): Boolean {
            enforceCaller()
            return true
        }

        override fun audioFailureCode(jobId: String): Int {
            val uid = enforceCaller()
            return jobs().failureCode(uid, jobId)
        }

        override fun cancelAudio(jobId: String) {
            val uid = enforceCaller()
            jobs().cancel(uid, jobId)
        }
    }

    override fun onBind(intent: Intent?): IBinder = endpoint

    override fun onUnbind(intent: Intent?): Boolean {
        synchronized(CompanionStatusService::class.java) { processJobs?.cancelCurrent() }
        return false
    }

    override fun onDestroy() {
        synchronized(CompanionStatusService::class.java) { processJobs?.cancelCurrent() }
        super.onDestroy()
    }
}
