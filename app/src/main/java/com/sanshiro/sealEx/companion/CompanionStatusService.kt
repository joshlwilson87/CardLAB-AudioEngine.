package com.sanshiro.sealEx.companion

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import com.cardlab.audioengine.ICompanionStatus

/** Status-only handshake. No acquisition or file access is exposed. */
class CompanionStatusService : Service() {
    private fun enforceCaller() {
        enforceCallingPermission("$packageName.permission.IMPORT_AUDIO", "Companion permission required")
        val uid = Binder.getCallingUid()
        val packages = packageManager.getPackagesForUid(uid)?.toSet().orEmpty()
        if (packages != setOf("com.cardlab.android") ||
            packageManager.checkSignatures(uid, applicationInfo.uid) != PackageManager.SIGNATURE_MATCH
        ) {
            throw SecurityException("Untrusted companion caller")
        }
    }

    private val endpoint = object : ICompanionStatus.Stub() {
        override fun protocolVersion(): Int {
            enforceCaller()
            return 1
        }

        override fun supportsAudioImport(): Boolean {
            enforceCaller()
            return false
        }
    }

    override fun onBind(intent: Intent?): IBinder = endpoint
}
