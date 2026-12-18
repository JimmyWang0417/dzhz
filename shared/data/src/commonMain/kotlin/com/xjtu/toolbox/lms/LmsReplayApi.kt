package com.xjtu.toolbox.lms

import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.decodeUrlComponentOrNull
import com.xjtu.toolbox.util.encodeUrlComponent
import com.xjtu.toolbox.util.safeBoolean
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeLong
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlin.time.TimeSource
import kotlin.time.Duration.Companion.minutes

internal const val LMS_REPLAY_ORIGIN = "https://rms-v5.xjtu.edu.cn"

/** Only the player URL requires the LMS login. The RMS requests use playback credentials. */
internal sealed interface LmsReplayRequest {
    val url: String

    class Player(activityId: Int) : LmsReplayRequest {
        override val url = "$LMS_SITE_URL/api/lessons/$activityId/player-url?from_page=course"
    }

    sealed interface Rms : LmsReplayRequest {
        val headers: Map<String, String>
    }

    class EmbeddedToken(token: String) : Rms {
        override val url = "$LMS_REPLAY_ORIGIN/api/v1/auth/embed-token?token=${encodeUrlComponent(token)}"
        override val headers: Map<String, String> = emptyMap()
    }

    class Captures(code: String, activityId: Int?, token: String?) : Rms {
        override val url = buildString {
            append("$LMS_REPLAY_ORIGIN/api/embed/lesson-activities/captures/${encodeUrlComponent(code)}")
            if (activityId != null) append("?lesson_activity_id=$activityId")
        }
        override val headers = if (token == null) emptyMap() else mapOf("Authorization" to "Bearer $token")
    }
}

internal class LmsReplayApi(private val request: suspend (LmsReplayRequest) -> JsonObject?) {
    private val lock = Mutex()
    private val replays = ReplayCache<Pair<String, Int?>, List<LmsReplayVideo>>()
    private val players = ReplayCache<Int, String>()
    private val tokens = ReplayCache<Int, String>()

    suspend fun videos(code: String, activityId: Int? = null): List<LmsReplayVideo> = lock.withLock {
        require(code.isNotBlank() && code != "." && code != ".." && code.none { it.isISOControl() })
        require(activityId == null || activityId > 0)
        val cacheKey = code to activityId
        replays[cacheKey]?.let { return@withLock it }
        val videos = fetch(code, activityId) ?: activityId?.let {
            players.remove(it)
            tokens.remove(it)
            fetch(code, it)
        } ?: return@withLock emptyList()
        currentCoroutineContext().ensureActive()
        if (videos.isNotEmpty()) replays[cacheKey] = videos
        videos
    }

    private suspend fun getToken(activityId: Int): String {
        tokens[activityId]?.let { return it }
        val player = players[activityId] ?: run {
            val playerUrl = request(LmsReplayRequest.Player(activityId))?.get("url").safeStringOrNull()
            val token = playerUrl?.queryParameter("token")?.takeIf(::validToken)
                ?: error("没有找到视频的播放凭证，请稍后重试")
            currentCoroutineContext().ensureActive()
            players[activityId] = token
            token
        }
        val response = request(LmsReplayRequest.EmbeddedToken(player))
        check(response != null && !response.hasReplayError()) { "获取课堂回放凭证失败" }
        val token = response["data"].safeStringOrNull()?.takeIf(::validToken)
            ?: error("未返回课堂回放凭证")
        currentCoroutineContext().ensureActive()
        tokens[activityId] = token
        return token
    }

    private suspend fun fetch(code: String, activityId: Int?): List<LmsReplayVideo>? {
        val token = activityId?.let { getToken(it) }
        val data = request(LmsReplayRequest.Captures(code, activityId, token)) ?: return null
        if (data.hasReplayError()) return null

        val videos = data.arr("lesson_videos").orEmpty().ifEmpty {
            data.obj("data")?.arr("lesson_videos").orEmpty()
        }
        return videos.mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            LmsReplayVideo(
                id = row["id"].safeInt(),
                label = row["label"].safeStringOrNull().orEmpty(),
                mute = row["mute"].safeBoolean(),
                isBestAudio = row["is_best_audio"].safeBoolean(),
                playType = row["play_type"].safeStringOrNull().orEmpty(),
                downloadUrl = row["download_url"].safeStringOrNull().orEmpty(),
                playUrl = row["play_url"].safeStringOrNull().orEmpty(),
                fileKey = row["file_key"].safeStringOrNull().orEmpty(),
                size = row["size"].safeLong(),
            )
        }
    }

    private fun JsonObject.hasReplayError() = obj("error")?.get("code").safeInt() != 0

    private fun String.queryParameter(name: String): String? {
        val raw = substringAfter('?', "").substringBefore('#').split('&')
            .firstOrNull { it.substringBefore('=') == name }
            ?.substringAfter('=', "")
            ?.takeIf(String::isNotEmpty)
            ?: return null
        return decodeUrlComponentOrNull(raw) ?: raw
    }

    private fun validToken(value: String) = value.isNotEmpty() && value.none { it.isWhitespace() || it.isISOControl() }
}

/** Holds only in-memory data owned by one LMS session. */
private class ReplayCache<K : Any, V : Any> {
    private val values = mutableMapOf<K, Pair<V, TimeSource.Monotonic.ValueTimeMark>>()

    operator fun get(key: K): V? {
        val (value, received) = values[key] ?: return null
        if (received.elapsedNow() > 10.minutes) {
            values.remove(key)
            return null
        }
        return value
    }

    operator fun set(key: K, value: V) {
        values[key] = value to TimeSource.Monotonic.markNow()
    }

    fun remove(key: K) {
        values.remove(key)
    }
}
