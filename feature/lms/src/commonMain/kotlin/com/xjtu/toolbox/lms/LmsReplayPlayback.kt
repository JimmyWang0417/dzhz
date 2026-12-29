package com.xjtu.toolbox.lms

import com.xjtu.toolbox.media.VideoPlayRequest

/** 播放优先用上游的在线播放地址，播不了或没有时用下载直链。 */
internal object LmsReplayPlayback {
    private const val HLS_MIME_TYPE = "application/x-mpegURL"
    private val hlsPlayTypes = setOf("hls", "m3u8", "application/x-mpegurl", "application/vnd.apple.mpegurl")

    private data class Stream(val url: String, val mimeType: String? = null, val fallback: String? = null)

    private fun LmsReplayVideo.stream(): Stream? {
        val onlineUrl = playUrl.trim()
        if (onlineUrl.isNotEmpty()) {
            return Stream(
                onlineUrl,
                HLS_MIME_TYPE.takeIf { playType.trim().lowercase() in hlsPlayTypes },
                downloadUrl.trim().takeIf { it.isNotEmpty() && it != onlineUrl },
            )
        }
        return downloadUrl.trim().takeIf { it.isNotEmpty() }?.let { Stream(it) }
    }

    /** 有能播的地址（在线播放地址或下载直链）。 */
    fun playable(video: LmsReplayVideo): Boolean = video.stream() != null

    fun single(title: String, video: LmsReplayVideo, headers: Map<String, String>): VideoPlayRequest? {
        val stream = video.stream() ?: return null
        val isInstructor = video.readableLabel == "教师画面" // l10n-ignore
        return VideoPlayRequest(
            title = "$title - ${video.readableLabel}",
            instructorUrl = stream.url.takeIf { isInstructor },
            encoderUrl = stream.url.takeUnless { isInstructor },
            isLive = false,
            headers = headers,
            instructorMimeType = stream.mimeType.takeIf { isInstructor },
            encoderMimeType = stream.mimeType.takeUnless { isInstructor },
            instructorFallbackUrl = stream.fallback.takeIf { isInstructor },
            encoderFallbackUrl = stream.fallback.takeUnless { isInstructor },
        )
    }

    fun dual(title: String, videos: List<LmsReplayVideo>, headers: Map<String, String>): VideoPlayRequest? {
        val playable = videos.mapNotNull { video -> video.stream()?.let { video.readableLabel to it } }
        val instructor = playable.firstOrNull { it.first == "教师画面" }?.second ?: return null // l10n-ignore
        val alternatives = playable.filter { it.second.url != instructor.url }
        val encoder = (alternatives.firstOrNull { it.first == "电脑屏幕" } ?: alternatives.firstOrNull())?.second // l10n-ignore
            ?: return null
        return VideoPlayRequest(
            title = title,
            instructorUrl = instructor.url,
            encoderUrl = encoder.url,
            isLive = false,
            headers = headers,
            startInDual = true,
            instructorMimeType = instructor.mimeType,
            encoderMimeType = encoder.mimeType,
            instructorFallbackUrl = instructor.fallback,
            encoderFallbackUrl = encoder.fallback,
        )
    }
}
