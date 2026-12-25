package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.runtime.BroadcastFrameClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel

/** 视频进度条在滑行途中被收起：宿主要知道结束了，不然播放时间一直停着不走。 */
class CouiSeekMotionTest {
    private val previews = mutableListOf<Float?>()
    private val seeks = mutableListOf<Float>()

    private fun motion(test: CouiSeekMotion.() -> Unit) {
        val scope = CoroutineScope(Dispatchers.Unconfined + BroadcastFrameClock() + Job())
        CouiSeekMotion(scope) { previews += it }.test()
        scope.cancel()
    }

    @Test fun aTapStillSeeksWhenTheBarGoesAway() = motion {
        tap(current = 0.1f, target = 0.8f, width = 300f) { seeks += it }
        dispose()
        assertEquals(listOf(0.8f), seeks); assertNull(previews.last())
    }

    @Test fun anUnfinishedDragIsDropped() = motion {
        beginDrag(0.1f, 0.1f); dragTo(0.6f)
        dispose()
        assertEquals(emptyList(), seeks); assertNull(previews.last())
    }
}
