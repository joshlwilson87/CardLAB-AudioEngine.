package com.sanshiro.sealEx

import android.annotation.SuppressLint
import android.app.Application
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.getSystemService
import com.google.android.material.color.DynamicColors
import com.sanshiro.sealEx.download.DownloaderV2
import com.sanshiro.sealEx.download.DownloaderV2Impl
import com.sanshiro.sealEx.ui.page.download.HomePageViewModel
import com.sanshiro.sealEx.ui.page.downloadv2.configure.DownloadDialogViewModel
import com.sanshiro.sealEx.ui.page.settings.directory.Directory
import com.sanshiro.sealEx.ui.page.settings.network.CookiesViewModel
import com.sanshiro.sealEx.ui.page.videolist.VideoListViewModel
import com.sanshiro.sealEx.util.AUDIO_DIRECTORY
import com.sanshiro.sealEx.util.COMMAND_DIRECTORY
import com.sanshiro.sealEx.util.DownloadUtil
import com.sanshiro.sealEx.util.FileUtil
import com.sanshiro.sealEx.util.FileUtil.createEmptyFile
import com.sanshiro.sealEx.util.FileUtil.getCookiesFile
import com.sanshiro.sealEx.util.FileUtil.getExternalDownloadDirectory
import com.sanshiro.sealEx.util.FileUtil.getExternalPrivateDownloadDirectory
import com.sanshiro.sealEx.util.NotificationUtil
import com.sanshiro.sealEx.util.PreferenceUtil
import com.sanshiro.sealEx.util.PreferenceUtil.getString
import com.sanshiro.sealEx.util.PreferenceUtil.updateString
import com.sanshiro.sealEx.util.SDCARD_URI
import com.sanshiro.sealEx.util.UpdateUtil
import com.sanshiro.sealEx.util.VIDEO_DIRECTORY
import com.sanshiro.sealEx.util.YT_DLP_VERSION
import com.tencent.mmkv.MMKV
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

class App : Application() {
    enum class ServiceOwner { LEGACY, QUEUE }
    enum class DownloadServiceState { Stopped, Starting, Running, Failed }

    override fun onCreate() {
        super.onCreate()
        MMKV.initialize(this)

        startKoin {
            androidLogger()
            androidContext(this@App)
            modules(
                module {
                    single<DownloaderV2> { DownloaderV2Impl(androidContext()) }
                    single { com.sanshiro.sealEx.external.ExternalDownloadManager(get()) }
                    viewModel { DownloadDialogViewModel(downloader = get()) }
                    viewModel { HomePageViewModel() }
                    viewModel { CookiesViewModel() }
                    viewModel { VideoListViewModel() }
                }
            )
        }

        context = applicationContext
        packageInfo =
            packageManager.run {
                if (Build.VERSION.SDK_INT >= 33)
                    getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
                else getPackageInfo(packageName, 0)
            }
        applicationScope = CoroutineScope(SupervisorJob())
        DynamicColors.applyToActivitiesIfAvailable(this)

        clipboard = getSystemService()!!
        connectivityManager = getSystemService()!!

        applicationScope.launch((Dispatchers.IO)) {
            try {
                YoutubeDL.init(this@App)
                FFmpeg.init(this@App)
                Aria2c.init(this@App)
                DownloadUtil.getCookiesContentFromDatabase().getOrNull()?.let {
                    FileUtil.writeContentToFile(it, getCookiesFile())
                }
                UpdateUtil.deleteOutdatedApk()
            } catch (th: Throwable) {
                withContext(Dispatchers.Main) { startCrashReportActivity(th) }
            }
        }

        videoDownloadDir = VIDEO_DIRECTORY.getString(getExternalDownloadDirectory().absolutePath)

        audioDownloadDir = AUDIO_DIRECTORY.getString(File(videoDownloadDir, "Audio").absolutePath)
        if (!PreferenceUtil.containsKey(COMMAND_DIRECTORY)) {
            COMMAND_DIRECTORY.updateString(videoDownloadDir)
        }
        if (Build.VERSION.SDK_INT >= 26) NotificationUtil.createNotificationChannel()

        Thread.setDefaultUncaughtExceptionHandler { _, e -> startCrashReportActivity(e) }
    }

    private fun startCrashReportActivity(th: Throwable) {
        th.printStackTrace()
        startActivity(
            Intent(this, CrashReportActivity::class.java)
                .setAction("$packageName.error_report")
                .apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    putExtra("error_report", getVersionReport() + "\n" + th.stackTraceToString())
                }
        )
    }

    companion object {
        lateinit var clipboard: ClipboardManager
        lateinit var videoDownloadDir: String
        lateinit var audioDownloadDir: String
        lateinit var applicationScope: CoroutineScope
        lateinit var connectivityManager: ConnectivityManager
        lateinit var packageInfo: PackageInfo

        // A queue owns one binding for its entire active lifetime. Legacy commands
        // hold a separate lease and cannot release the active queue's service.
        private val serviceOwners = mutableSetOf<ServiceOwner>()
        private var serviceBound = false
        private val serviceState = MutableStateFlow(DownloadServiceState.Stopped)
        val downloadServiceState = serviceState.asStateFlow()
        val isServiceRunning: Boolean
            get() = serviceState.value == DownloadServiceState.Running

        private val connection =
            object : ServiceConnection {
                override fun onServiceConnected(className: ComponentName, service: IBinder) {
                    serviceConnected()
                }

                override fun onServiceDisconnected(className: ComponentName) {
                    serviceDisconnected()
                }

                override fun onNullBinding(className: ComponentName) {
                    serviceBindingFailed()
                }

                override fun onBindingDied(className: ComponentName) {
                    serviceBindingFailed()
                }
            }

        @Synchronized
        private fun serviceConnected() {
            if (serviceBound) serviceState.value = DownloadServiceState.Running
        }

        @Synchronized
        private fun serviceDisconnected() {
            if (serviceBound) serviceState.value = DownloadServiceState.Starting
        }

        @Synchronized
        private fun serviceBindingFailed() {
            releaseBinding()
            serviceState.value =
                if (serviceOwners.isEmpty()) DownloadServiceState.Stopped
                else DownloadServiceState.Failed
        }

        // Called by the user-facing enqueue/restart action, before its activity closes.
        @Synchronized
        fun startService(owner: ServiceOwner = ServiceOwner.LEGACY) {
            serviceOwners.add(owner)
            if (serviceBound) return
            serviceBound = true
            serviceState.value = DownloadServiceState.Starting
            try {
                val intent = Intent(context.applicationContext, DownloadService::class.java)
                if (!context.applicationContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)) {
                    serviceBindingFailed()
                }
            } catch (e: SecurityException) {
                Log.e("SealDownloadService", "Service binding rejected", e)
                serviceBindingFailed()
            } catch (e: IllegalStateException) {
                Log.e("SealDownloadService", "Service binding rejected", e)
                serviceBindingFailed()
            }
        }

        @Synchronized
        fun stopService(owner: ServiceOwner = ServiceOwner.LEGACY) {
            serviceOwners.remove(owner)
            if (serviceOwners.isNotEmpty()) return
            releaseBinding()
            serviceState.value = DownloadServiceState.Stopped
        }

        private fun releaseBinding() {
            if (!serviceBound) return
            serviceBound = false
            try {
                context.applicationContext.unbindService(connection)
            } catch (e: IllegalArgumentException) {
                Log.w("SealDownloadService", "Service already unbound", e)
            }
        }

        val privateDownloadDir: String
            get() =
                getExternalPrivateDownloadDirectory().run {
                    createEmptyFile(".nomedia")
                    absolutePath
                }

        fun updateDownloadDir(uri: Uri, directoryType: Directory) {
            when (directoryType) {
                Directory.AUDIO -> {
                    val path = FileUtil.getRealPath(uri)
                    audioDownloadDir = path
                    PreferenceUtil.encodeString(AUDIO_DIRECTORY, path)
                }

                Directory.VIDEO -> {
                    val path = FileUtil.getRealPath(uri)
                    videoDownloadDir = path
                    PreferenceUtil.encodeString(VIDEO_DIRECTORY, path)
                }

                Directory.CUSTOM_COMMAND -> {
                    val path = FileUtil.getRealPath(uri)
                }

                Directory.SDCARD -> {
                    context.contentResolver?.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                    PreferenceUtil.encodeString(SDCARD_URI, uri.toString())
                }
            }
        }

        fun getVersionReport(): String {
            val versionName = packageInfo.versionName
            val page = packageInfo
            val versionCode =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    packageInfo.longVersionCode
                } else {
                    packageInfo.versionCode.toLong()
                }
            val release =
                if (Build.VERSION.SDK_INT >= 30) {
                    Build.VERSION.RELEASE_OR_CODENAME
                } else {
                    Build.VERSION.RELEASE
                }
            return StringBuilder()
                .append("App version: $versionName ($versionCode)\n")
                .append("Device information: Android $release (API ${Build.VERSION.SDK_INT})\n")
                .append("Supported ABIs: ${Build.SUPPORTED_ABIS.contentToString()}\n")
                .append("Yt-dlp version: ${YT_DLP_VERSION.getString()}\n")
                .toString()
        }

        fun isFDroidBuild(): Boolean = BuildConfig.FLAVOR == "fdroid"

        fun isDebugBuild(): Boolean = BuildConfig.DEBUG

        @SuppressLint("StaticFieldLeak") lateinit var context: Context
    }
}
