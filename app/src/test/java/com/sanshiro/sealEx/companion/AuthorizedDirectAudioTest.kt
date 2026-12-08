package com.sanshiro.sealEx.companion

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class AuthorizedDirectAudioTest {
    @Test fun onlyKnownDirectFileSources() {
        val c = AuthorizedSourcePolicy.COMMONS
        val a = AuthorizedSourcePolicy.ARCHIVE
        assertNotNull(AuthorizedSourcePolicy.parse(c, "https://upload.wikimedia.org/wikipedia/commons/a/ab/file.ogg"))
        assertNotNull(AuthorizedSourcePolicy.parse(a, "https://archive.org/download/item/file.mp3"))
        assertNotNull(AuthorizedSourcePolicy.parse(a, "https://ia800123.us.archive.org/items/item/file.mp3"))
        for (url in listOf(
            "http://upload.wikimedia.org/wikipedia/file.ogg",
            "https://upload.wikimedia.org.evil.example/wikipedia/file.ogg",
            "https://user:secret@upload.wikimedia.org/wikipedia/file.ogg",
            "https://upload.wikimedia.org:444/wikipedia/file.ogg",
            "https://upload.wikimedia.org/wikipedia/file.ogg?token=secret",
            "https://upload.wikimedia.org/wikipedia/file.ogg#fragment",
            "https://upload.wikimedia.org/other/file.ogg",
            "https://127.0.0.1/wikipedia/file.ogg",
            "https://archive.org/download/item/file.mp3",
        )) assertNull(url, AuthorizedSourcePolicy.parse(c, url))
        assertNull(AuthorizedSourcePolicy.parse(a, "https://notarchive.org/download/item/file.mp3"))
        assertNull(AuthorizedSourcePolicy.parse(a, "https://archive.org/details/item"))
        assertNull(AuthorizedSourcePolicy.parse("unknown", "https://archive.org/download/item/file.mp3"))
    }

    @Test fun directFilesRequirePublicDomainAndSameHostRedirect() {
        val d = AuthorizedSourcePolicy.DIRECT
        val initial = AuthorizedSourcePolicy.parse(d, "https://music.example.org/owned/song.mp3")!!
        val next = AuthorizedSourcePolicy.parse(d, "https://music.example.org/other/song.flac")!!
        val foreign = AuthorizedSourcePolicy.parse(d, "https://other.example.org/song.mp3")!!
        assertTrue(AuthorizedSourcePolicy.permitsRedirect(d, initial, next))
        assertFalse(AuthorizedSourcePolicy.permitsRedirect(d, initial, foreign))
        for (url in listOf("https://music.example.org/watch", "https://music.example.org/song.mp3?token=x",
            "https://127.0.0.1/song.mp3", "https://host.local/song.mp3", "https://localhost/song.mp3",
            "https://archive.org/details/song.mp3", "https://upload.wikimedia.org/other/song.mp3",
            "https://music.example.org/song.mp4", "https://music.example.org/song.mp3/")) {
            assertNull(url, AuthorizedSourcePolicy.parse(d, url))
        }
    }

    @Test fun rejectsPrivateAndSpecialAddresses() {
        for (ip in listOf("0.0.0.0", "127.0.0.1", "10.1.2.3", "172.16.2.3", "192.168.0.1",
            "169.254.169.254", "100.64.0.1", "192.0.2.1", "198.18.0.1", "224.0.0.1",
            "::1", "fc00::1", "fe80::1", "2001:db8::1", "2002::1", "::ffff:127.0.0.1")) {
            assertFalse(ip, AuthorizedSourcePolicy.publicAddress(InetAddress.getByName(ip)))
        }
        assertTrue(AuthorizedSourcePolicy.publicAddress(InetAddress.getByName("8.8.8.8")))
        assertTrue(AuthorizedSourcePolicy.publicAddress(InetAddress.getByName("2606:4700::1111")))
    }

    @Test fun boundedCopyReportsProgress() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val output = ByteArrayOutputStream()
        val updates = mutableListOf<Long>()
        assertEquals(4L, copyApprovedAudio(ByteArrayInputStream(bytes), output, 4,
            AcquisitionCancellation(), 4) { count, _ -> updates.add(count) })
        assertArrayEquals(bytes, output.toByteArray())
        assertEquals(listOf(4L), updates)
    }

    @Test fun rejectsOverrunTruncationEmptyAndInvalidLength() {
        for ((size, declared, limit) in listOf(Triple(5, null, 4L), Triple(3, 4L, 4L),
            Triple(0, null, 4L), Triple(1, 0L, 4L), Triple(1, 5L, 4L), Triple(5, 4L, 8L))) {
            val result = runCatching {
                copyApprovedAudio(ByteArrayInputStream(ByteArray(size)), ByteArrayOutputStream(),
                    declared, AcquisitionCancellation(), limit)
            }
            assertTrue("size=$size declared=$declared limit=$limit", result.isFailure)
        }
    }

    @Test fun cancellationPreventsCopyAndRejectsPartialResult() {
        val cancelled = AcquisitionCancellation().apply { cancel() }
        val output = ByteArrayOutputStream()
        assertTrue(runCatching {
            copyApprovedAudio(ByteArrayInputStream(byteArrayOf(1)), output, 1, cancelled)
        }.exceptionOrNull() is CancellationException)
        assertEquals(0, output.size())
        val during = AcquisitionCancellation()
        assertTrue(runCatching {
            copyApprovedAudio(ByteArrayInputStream(byteArrayOf(1)), output, 1, during) { _, _ -> during.cancel() }
        }.exceptionOrNull() is CancellationException)
    }
}
