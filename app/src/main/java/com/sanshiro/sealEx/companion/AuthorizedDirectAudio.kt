package com.sanshiro.sealEx.companion

import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Restricted direct-file acquisition primitive, not an exposed Binder API.
 * No generic downloader, credentials, cookies, arbitrary options or file paths.
 * The caller must independently establish rights to the recording before use.
 */
internal object AuthorizedSourcePolicy {
    const val COMMONS = "commons"
    const val ARCHIVE = "archive"
    const val DIRECT = "direct"
    private val audioExtensions = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac")

    fun parse(source: String, raw: String): HttpUrl? {
        if (raw.length !in 1..4096 || raw.any { it.code <= 32 || it.code == 127 }) return null
        val url = raw.toHttpUrlOrNull() ?: return null
        return url.takeIf { permits(source, it) }
    }

    fun permits(source: String, url: HttpUrl): Boolean {
        if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() ||
            url.password.isNotEmpty() || url.fragment != null || url.query != null ||
            url.toString().length > 4096) return false
        return when (source) {
            COMMONS -> url.host == "upload.wikimedia.org" &&
                url.encodedPath.startsWith("/wikipedia/")
            ARCHIVE -> (url.host == "archive.org" || url.host.endsWith(".archive.org")) &&
                (url.encodedPath.startsWith("/download/") || url.encodedPath.startsWith("/items/"))
            DIRECT -> directFile(url)
            else -> false
        }
    }

    private fun directFile(url: HttpUrl): Boolean {
        val host = url.host
        if (!host.contains('.') || host.endsWith('.') || host.contains(':') ||
            host.all { it.isDigit() || it == '.' } ||
            listOf(".local", ".localhost", ".internal", ".home.arpa").any(host::endsWith)) return false
        // Generic direct files cannot bypass the dedicated provider path policy.
        if (host == "upload.wikimedia.org" || host == "archive.org" || host.endsWith(".archive.org")) return false
        return url.encodedPath.substringAfterLast('/').substringAfterLast('.', "").lowercase(java.util.Locale.ROOT) in audioExtensions
    }

    fun permitsRedirect(source: String, initial: HttpUrl, next: HttpUrl): Boolean =
        permits(source, next) && (source != DIRECT || initial.host == next.host)

    fun publicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val b = address.address.map { it.toInt() and 255 }
        if (b.size == 16) {
            val (a, c, d, e) = b
            return a in 0x20..0x3f &&
                !(a == 0x20 && c == 0x01 && d < 0x02) &&
                !(a == 0x20 && c == 0x01 && d == 0x0d && e == 0xb8) &&
                !(a == 0x20 && c == 0x02) &&
                !(a == 0x3f && c == 0xff && d < 0x10)
        }
        if (b.size != 4) return false
        val (a, c, d) = b
        return a in 1..223 && !(a == 100 && c in 64..127) &&
            !(a == 192 && c == 0 && d in listOf(0, 2)) &&
            !(a == 192 && c == 88 && d == 99) &&
            !(a == 198 && c in 18..19) &&
            !(a == 198 && c == 51 && d == 100) &&
            !(a == 203 && c == 0 && d == 113)
    }
}

internal class AcquisitionCancellation {
    private var cancelled = false
    private var active: Call? = null

    @Synchronized fun check() {
        if (cancelled) throw CancellationException("Audio acquisition cancelled")
    }

    @Synchronized fun attach(call: Call) {
        if (cancelled) {
            call.cancel()
            throw CancellationException("Audio acquisition cancelled")
        }
        check(active == null) { "An acquisition call is already active" }
        active = call
    }

    @Synchronized fun detach(call: Call) {
        if (active === call) active = null
    }

    @Synchronized fun cancel() {
        cancelled = true
        active?.cancel()
    }
}

internal const val MAX_APPROVED_AUDIO_BYTES = 128L * 1024 * 1024

/** The owner must discard the entire destination on any failure. */
internal fun copyApprovedAudio(
    input: InputStream,
    output: OutputStream,
    declaredLength: Long?,
    cancellation: AcquisitionCancellation,
    maxBytes: Long = MAX_APPROVED_AUDIO_BYTES,
    progress: (Long, Long?) -> Unit = { _, _ -> },
): Long {
    require(maxBytes in 1..MAX_APPROVED_AUDIO_BYTES)
    require(declaredLength == null || declaredLength in 1..maxBytes) { "Audio size outside limit" }
    val buffer = ByteArray(32 * 1024)
    var total = 0L
    while (true) {
        cancellation.check()
        val count = input.read(buffer)
        cancellation.check()
        if (count == -1) break
        check(count > 0) { "Invalid audio stream" }
        check(count.toLong() <= maxBytes - total) { "Audio exceeds size limit" }
        if (declaredLength != null) check(count.toLong() <= declaredLength - total) { "Audio length mismatch" }
        output.write(buffer, 0, count)
        total += count
        progress(total, declaredLength)
    }
    check(total > 0 && (declaredLength == null || total == declaredLength)) { "Incomplete audio stream" }
    cancellation.check()
    output.flush()
    return total
}

internal class AudioSourceHttpFailure(val status: Int) : java.io.IOException("Audio source HTTP failure")

internal class AuthorizedDirectAudio {
    private val client = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .cookieJar(CookieJar.NO_COOKIES)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                Dns.SYSTEM.lookup(hostname).also { addresses ->
                    if (addresses.isEmpty() || addresses.any { !AuthorizedSourcePolicy.publicAddress(it) }) {
                        throw UnknownHostException("Destination is not public")
                    }
                }
        })
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(2, TimeUnit.MINUTES)
        .build()

    /** Blocking: run on a bounded worker. No output is valid unless this returns successfully. */
    fun acquire(
        source: String,
        approvedUrl: String,
        output: OutputStream,
        cancellation: AcquisitionCancellation,
        progress: (Long, Long?) -> Unit = { _, _ -> },
    ): Long {
        val initial = requireNotNull(AuthorizedSourcePolicy.parse(source, approvedUrl)) { "Unsupported audio source" }
        var url = initial
        repeat(4) {
            cancellation.check()
            check(AuthorizedSourcePolicy.permitsRedirect(source, initial, url)) { "Unsupported redirect" }
            val request = Request.Builder().url(url)
                .header("User-Agent", "CardLAB-AudioEngine/2.0 (https://github.com/joshlwilson87/CardLAB-AudioEngine.)")
                .header("Accept-Encoding", "identity").build()
            val call = client.newCall(request)
            cancellation.attach(call)
            try {
                call.execute().use { response ->
                    cancellation.check()
                    if (response.code in listOf(301, 302, 303, 307, 308)) {
                        url = requireNotNull(response.header("Location")?.let(url::resolve)) { "Invalid redirect" }
                        check(AuthorizedSourcePolicy.permitsRedirect(source, initial, url)) { "Unsupported redirect" }
                    } else {
                        if (response.code != 200) throw AudioSourceHttpFailure(response.code)
                        check(response.header("Content-Encoding").let { it == null || it.equals("identity", true) }) {
                            "Unsupported audio encoding"
                        }
                        val body = requireNotNull(response.body)
                        val mime = body.contentType()
                        check(mime != null && (mime.type == "audio" ||
                            (mime.type == "application" && mime.subtype in listOf("ogg", "octet-stream")))) {
                            "Unsupported audio content"
                        }
                        return body.byteStream().use { stream ->
                            copyApprovedAudio(stream, output, body.contentLength().takeIf { it >= 0 }, cancellation,
                                progress = progress)
                        }
                    }
                }
            } finally {
                cancellation.detach(call)
            }
        }
        error("Too many audio redirects")
    }
}
