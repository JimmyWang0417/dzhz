package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.media.VideoLaneEvent
import com.xjtu.toolbox.termreport.MusicOutput
import io.ktor.client.request.prepareGet
import io.ktor.http.HttpHeaders

internal suspend fun publicRedirect(url: String) =
    campusPublicClient.prepareGet(url).execute { it.status.value to it.headers[HttpHeaders.Location] }

internal class HarmonyMusicOutput(ownsSession: () -> Boolean) : MusicOutput {
    private val lane = HarmonyVideoLane(emptyMap(), false, ownsSession, audioOnly = true, loop = true)

    override fun prepare(url: String, ready: () -> Unit, failed: () -> Unit) {
        lane.observe { event ->
            when (event) {
                VideoLaneEvent.READY -> ready()
                VideoLaneEvent.BUFFERING -> Unit
                else -> failed()
            }
        }
        lane.prepare(url, "audio/mpeg", null)
    }

    override fun output(play: Boolean, volume: Float) =
        lane.applyOutput(video = false, audio = true, volume = volume, focus = play, play = play)

    override fun release() = lane.release()
}
