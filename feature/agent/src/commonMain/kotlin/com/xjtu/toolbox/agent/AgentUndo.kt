package com.xjtu.toolbox.agent

import com.xjtu.toolbox.agent.l10n.AgentStrings
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.platform.showUndo
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * 小岱做完以后说一声。底部只有一个位置，新的会顶掉旧的，所以几秒内接连改了几处就合成一条，一起撤销。
 */
internal object AgentUndo {
    private class Change(val undo: suspend () -> Unit)

    /** 和提示条停留的时间一样长。 */
    private val KEEP = 5.seconds
    private val lock = Any()
    private var recent = emptyList<Change>()
    private var lastAt: TimeSource.Monotonic.ValueTimeMark? = null

    /** 一件做完再做下一件：同一条偏好改过两次，得先撤后一次。 */
    private val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            for (undo in queue) runCatching { undo() }.onFailure { showFailure(AgentStrings.current.undoFailed) }
        }
    }

    private fun showing(): List<Change> = recent.takeIf { lastAt?.let { at -> at.elapsedNow() < KEEP } == true }.orEmpty()

    fun offer(done: String, undo: suspend () -> Unit) {
        val all = synchronizedBlock(lock) {
            (showing() + Change(undo)).also {
                recent = it
                lastAt = TimeSource.Monotonic.markNow()
            }
        }
        showUndo(if (all.size == 1) done else AgentStrings.current.doneSeveral(all.size)) {
            synchronizedBlock(lock) { recent = recent - all.toSet() }
            all.asReversed().forEach { queue.trySend(it.undo) }
        }
    }

    /** 不用撤销、只给一个按钮的；还有能撤销的没收起时不顶掉它，只在顶上说一句。 */
    fun tell(done: String, action: String, onAction: () -> Unit) {
        if (synchronizedBlock(lock) { showing().isNotEmpty() }) showBriefMessage(done) else showUndo(done, action, onAction)
    }

    internal fun resetForTest() = synchronizedBlock(lock) { recent = emptyList() }
}
