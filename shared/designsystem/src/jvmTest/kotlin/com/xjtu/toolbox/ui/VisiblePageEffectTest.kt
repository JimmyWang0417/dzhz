package com.xjtu.toolbox.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.xjtu.toolbox.ui.components.PageSignal
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class VisiblePageEffectTest {
    @Test fun hostStopHiddenTabAndTransitionCancelAndRestartOnlyOnce() = runTest {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        val shown = mutableStateOf(true)
        val moving = mutableStateOf(false)
        var starts = 0
        var active = 0
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val job = launch {
                owner.lifecycle.repeatWhilePageVisible(PageSignal { shown.value }, PageSignal { moving.value }) {
                    starts++
                    active++
                    try { awaitCancellation() } finally { active-- }
                }
            }
            fun checkState(expectedStarts: Int, expectedActive: Int) {
                Snapshot.sendApplyNotifications()
                runCurrent()
                assertEquals(expectedStarts, starts)
                assertEquals(expectedActive, active)
            }
            try {
                owner.lifecycle.currentState = Lifecycle.State.CREATED
                checkState(0, 0)
                owner.lifecycle.currentState = Lifecycle.State.STARTED
                checkState(1, 1)
                owner.lifecycle.currentState = Lifecycle.State.RESUMED
                checkState(1, 1)
                owner.lifecycle.currentState = Lifecycle.State.CREATED
                checkState(1, 0)
                shown.value = false
                checkState(1, 0)
                owner.lifecycle.currentState = Lifecycle.State.STARTED
                checkState(1, 0)
                shown.value = true
                checkState(2, 1)
                moving.value = true
                checkState(2, 0)
                moving.value = false
                checkState(3, 1)
                shown.value = false
                checkState(3, 0)
                shown.value = true
                checkState(4, 1)
            } finally {
                job.cancelAndJoin()
            }
            assertEquals(0, active)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
