package com.sanshiro.sealEx.download

import com.sanshiro.sealEx.download.Task.DownloadState
import com.sanshiro.sealEx.download.Task.RestartableAction
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundServiceQueueTest {
    @Test
    fun allActivePhasesKeepServiceIncludingReadyToDownload() {
        val active = listOf(
            DownloadState.Idle,
            DownloadState.FetchingInfo(taskId = "test"),
            DownloadState.ReadyWithInfo,
            DownloadState.Running(taskId = "test"),
        )
        active.forEach { state -> assertTrue(state.toString(), state.requiresForegroundService()) }
    }

    @Test
    fun terminalPhasesReleaseService() {
        val terminal = listOf(
            DownloadState.Completed(null),
            DownloadState.Canceled(RestartableAction.FetchInfo),
            DownloadState.Error(action = RestartableAction.Download),
        )
        terminal.forEach { state -> assertFalse(state.toString(), state.requiresForegroundService()) }
    }

    @Test
    fun queuedTaskKeepsServiceWhenAnotherFinishes() {
        val states = listOf(DownloadState.Completed(null), DownloadState.ReadyWithInfo)
        assertTrue(states.any { it.requiresForegroundService() })
    }
}
