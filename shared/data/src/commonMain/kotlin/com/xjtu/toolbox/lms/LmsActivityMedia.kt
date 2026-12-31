package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.safeBoolean
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeLong
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/** 填充原版活动详情里的媒体字段；回放鉴权仍归会话层负责。 */
internal suspend fun withLmsActivityMedia(
    detail: LmsActivity,
    row: JsonObject,
    includeReplayVideos: Boolean = true,
    loadReplays: suspend (String, Int) -> List<LmsReplayVideo>,
): LmsActivity {
    val data = row.obj("data")
    val external = data?.obj("external_live_detail")
    return when (detail.type) {
        LmsActivityType.LESSON -> fillLessonMedia(detail, row, data, external, loadReplays, includeReplayVideos)
        LmsActivityType.LECTURE_LIVE -> fillLectureLiveMedia(detail, external, loadReplays, includeReplayVideos)
        else -> detail
    }
}

private suspend fun fillLessonMedia(
    detail: LmsActivity,
    row: JsonObject,
    data: JsonObject?,
    external: JsonObject?,
    loadReplays: suspend (String, Int) -> List<LmsReplayVideo>,
    includeReplayVideos: Boolean,
): LmsActivity {
    val properties = row.obj("lesson_resource")?.obj("properties")
    val replayCode = row["replay_code"].nonEmptyText()
        ?: properties?.get("replay_code").nonEmptyText()
        ?: external?.get("replay_id").nonEmptyText()
    val videos = if (includeReplayVideos) loadLmsReplays(replayCode, detail.id, loadReplays) else emptyList()
    return detail.copy(
        replayCode = replayCode,
        lessonStart = data?.get("lesson_start").safeStringOrNull(),
        lessonEnd = data?.get("lesson_end").safeStringOrNull(),
        replayVideos = videos,
        replayDownloadUrls = videos.mapNotNull { it.downloadUrl.takeIf(String::isNotEmpty) },
        replayVideoCount = videos.size,
    )
}

private suspend fun fillLectureLiveMedia(
    detail: LmsActivity,
    external: JsonObject?,
    loadReplays: suspend (String, Int) -> List<LmsReplayVideo>,
    includeReplayVideos: Boolean = true,
): LmsActivity {
    val replayId = external?.get("replay_id").nonEmptyText()
        ?: external?.get("replay_id").safeInt().takeIf { it > 0 }?.toString()
    val inline = external?.arr("replay_videos").orEmpty()
        .mapNotNull(::parseInlineReplayVideo)
        .filter { it.playUrl.isNotBlank() || it.downloadUrl.isNotBlank() }
    val streams = external?.arr("streams").orEmpty().mapNotNull(::parseLiveStream)
    val room = external?.obj("room")
    return detail.copy(
        replayCode = replayId,
        liveRoomName = room?.get("room_name").safeStringOrNull(),
        liveRoomCode = room?.get("room_code").safeStringOrNull(),
        liveStatus = external?.get("status").safeStringOrNull(),
        liveInstructorNames = external?.arr("instructor_names").orEmpty().mapNotNull { it.safeStringOrNull() },
        liveStreams = streams,
        liveReplayVideos = if (includeReplayVideos) inline.ifEmpty { loadLmsReplays(replayId, detail.id, loadReplays) } else inline,
        externalLiveId = external?.get("id").safeInt(),
        viewLive = external?.get("view_live").safeBoolean(),
        viewRecord = external?.get("view_record").safeBoolean(),
    )
}

private fun parseInlineReplayVideo(element: kotlinx.serialization.json.JsonElement): LmsReplayVideo? {
    val video = element as? JsonObject ?: return null
    val url = video["url"].safeStringOrNull().orEmpty()
    return LmsReplayVideo(
        id = video["id"].safeInt().takeIf { it > 0 } ?: video["camera_id"].safeInt(),
        label = video["label"].safeStringOrNull() ?: video["camera_type"].safeStringOrNull().orEmpty(),
        mute = video["mute"].safeBoolean() || video["mute"].safeInt() == 1,
        isBestAudio = video["is_best_audio"].safeBoolean(),
        playType = video["play_type"].safeStringOrNull() ?: video["media_protocol"].safeStringOrNull().orEmpty(),
        downloadUrl = video["download_url"].safeStringOrNull()?.takeIf(String::isNotBlank) ?: url,
        playUrl = video["play_url"].safeStringOrNull()?.takeIf(String::isNotBlank) ?: url,
        fileKey = video["file_key"].safeStringOrNull().orEmpty(),
        size = video["size"].safeLong(),
    )
}

private fun parseLiveStream(element: kotlinx.serialization.json.JsonElement): LmsLiveStream? {
    val stream = element as? JsonObject ?: return null
    val src = stream["src"].safeStringOrNull() ?: stream["stream_url"].safeStringOrNull().orEmpty()
    if (src.isEmpty()) return null
    return LmsLiveStream(
        label = stream["label"].safeStringOrNull().orEmpty(),
        src = src,
        mute = stream["mute"].safeBoolean() || stream["muted"].safeBoolean(),
        type = stream["type"].safeStringOrNull() ?: "application/x-mpegURL",
    )
}

private fun kotlinx.serialization.json.JsonElement?.nonEmptyText(): String? =
    safeStringOrNull()?.takeIf { it.isNotEmpty() }

private suspend fun loadLmsReplays(
    code: String?,
    id: Int,
    load: suspend (String, Int) -> List<LmsReplayVideo>,
): List<LmsReplayVideo> {
    if (code == null) return emptyList()
    return try {
        load(code, id)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (switched: AccountSwitchedException) {
        throw switched
    } catch (_: Exception) {
        emptyList()
    }
}
