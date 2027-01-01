package com.xjtu.toolbox.harmony

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.xjtu.toolbox.game.MergeDisplay
import com.xjtu.toolbox.game.merge.MergeGameSession
import com.xjtu.toolbox.mobile.KtorGameSurfaceHandle
import io.github.dzhz.ui.platform.decodeImageFull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import xjtutoolbox.shared.designsystem.generated.resources.Res

internal suspend fun hopLandmarks() = withContext(Dispatchers.Default) {
    listOf("library", "gate", "mainhall", "torch", "shell", "monument", "sails", "ihub4", "ihub5").map {
        checkNotNull(decodeImageFull(Res.readBytes("drawable/hop_landmark_$it.webp")))
    }
}

/** A bridge signal ID identifies this local surface. No page can supply a URL or script. */
internal class GameSurface(private val session: MergeGameSession, private val lost: () -> Unit) : KtorGameSurfaceHandle {
    override var ready by mutableStateOf(false)
        private set
    private val token = Host.newSignalId()
    private var last: String? = null

    override fun display(bounds: Rect, state: MergeDisplay) {
        if (bounds.isEmpty) return
        val value = buildJsonObject {
            put("token", token)
            put("x", bounds.left)
            put("y", bounds.top)
            put("width", bounds.width)
            put("height", bounds.height)
            put("dark", state.dark)
            put("paused", state.paused)
            put("restart", state.restart)
            put("best", session.bestScore())
        }.toString()
        if (value == last) return
        last = value
        owner = this
        Host.post("gameSurface", value)
    }

    override fun close() {
        if (owner === this) {
            owner = null
            Host.post("gameClose", token.toString())
        }
    }

    companion object {
        private var owner: GameSurface? = null
        fun detach() { owner = null }

        fun receive(id: Int, event: Int, value: String) {
            val surface = owner?.takeIf { it.token == id } ?: return
            if (event == 9) {
                surface.ready = true
                return
            }
            if (event == 6) {
                owner = null
                surface.lost()
                return
            }
            val target = surface.session
            if (value.length > 64) return
            if (event == 5) {
                val rate = value.substringAfter(':').toFloatOrNull() ?: return
                if (rate in 0.5f..2f) target.playSound(value.substringBefore(':'), rate)
                return
            }
            if (event == 7) {
                com.xjtu.toolbox.game.merge.clearMergeGameBestScore()
                return
            }
            val score = value.toIntOrNull()?.takeIf { it >= 0 } ?: return
            when (event) {
                1, 2 -> target.progress(score, event == 2)
                3, 8 -> target.submitScore(score)
                4 -> target.finishRun(score)
            }
        }
    }
}
