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

/** The original activity-detail media fields. The session still owns replay authorization. */
internal suspend fun withLmsActivityMedia(
    detail: LmsActivity,
    row: JsonObject,
    loadReplays: suspend (String, Int) -> List<LmsReplayVideo>,
): LmsActivity {
    val data = row.obj("data")
    val external = data?.obj("external_live_detail")
    return when (detail.type) {
        LmsActivityType.LESSON -> {
            val properties = row.obj("lesson_resource")?.obj("properties")
            val replayCode = row["replay_code"].safeStringOrNull()?.takeIf { it.isNotEmpty() }
                ?: properties?.get("replay_code").safeStringOrNull()?.takeIf { it.isNotEmpty() }
                ?: external?.get("replay_id").safeStringOrNull()?.takeIf { it.isNotEmpty() }
            val videos = loadLmsReplays(replayCode, detail.id, loadReplays)
            detail.copy(
                replayCode = replayCode,
                lessonStart = data?.get("lesson_start").safeStringOrNull(),
                lessonEnd = data?.get("lesson_end").safeStringOrNull(),
                replayVideos = videos,
                replayDownloadUrls = videos.mapNotNull { video -> video.downloadUrl.takeIf(String::isNotEmpty) },
                replayVideoCount = videos.size,
            )
        }

        LmsActivityType.LECTURE_LIVE -> {
            val replayId = external?.get("replay_id").safeStringOrNull()?.takeIf { it.isNotEmpty() }
                ?: external?.get("replay_id").safeInt().takeIf { it > 0 }?.toString()
            val inline = external?.arr("replay_videos").orEmpty().mapNotNull { element ->
                val video = element as? JsonObject ?: return@mapNotNull null
                val url = video["url"].safeStringOrNull().orEmpty()
                LmsReplayVideo(
                    id = video["id"].safeInt().takeIf { it > 0 } ?: video["camera_id"].safeInt(),
                    label = video["label"].safeStringOrNull()
                        ?: video["camera_type"].safeStringOrNull().orEmpty(),
                    mute = video["mute"].safeBoolean() || video["mute"].safeInt() == 1,
                    isBestAudio = video["is_best_audio"].safeBoolean(),
                    playType = video["play_type"].safeStringOrNull()
                        ?: video["media_protocol"].safeStringOrNull().orEmpty(),
                    downloadUrl = video["download_url"].safeStringOrNull()?.takeIf(String::isNotBlank) ?: url,
                    playUrl = video["play_url"].safeStringOrNull()?.takeIf(String::isNotBlank) ?: url,
                    fileKey = video["file_key"].safeStringOrNull().orEmpty(),
                    size = video["size"].safeLong(),
                )
            }
            val streams = external?.arr("streams").orEmpty().mapNotNull { element ->
                val stream = element as? JsonObject ?: return@mapNotNull null
                val src = stream["src"].safeStringOrNull()
                    ?: stream["stream_url"].safeStringOrNull().orEmpty()
                if (src.isEmpty()) return@mapNotNull null
                LmsLiveStream(
                    label = stream["label"].safeStringOrNull().orEmpty(),
                    src = src,
                    mute = stream["mute"].safeBoolean() || stream["muted"].safeBoolean(),
                    type = stream["type"].safeStringOrNull() ?: "application/x-mpegURL",
                )
            }
            val room = external?.obj("room")
            detail.copy(
                replayCode = replayId,
                liveRoomName = room?.get("room_name").safeStringOrNull(),
                liveRoomCode = room?.get("room_code").safeStringOrNull(),
                liveStatus = external?.get("status").safeStringOrNull(),
                liveInstructorNames = external?.arr("instructor_names").orEmpty().mapNotNull { it.safeStringOrNull() },
                liveStreams = streams,
                liveReplayVideos = inline.ifEmpty { loadLmsReplays(replayId, detail.id, loadReplays) },
                externalLiveId = external?.get("id").safeInt(),
                viewLive = external?.get("view_live").safeBoolean(),
                viewRecord = external?.get("view_record").safeBoolean(),
            )
        }

        else -> detail
    }
}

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
