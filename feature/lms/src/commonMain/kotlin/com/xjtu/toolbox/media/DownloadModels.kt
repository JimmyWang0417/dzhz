package com.xjtu.toolbox.media

import com.xjtu.toolbox.lms.LmsReplayVideo
import com.xjtu.toolbox.lms.replayDownloadKey
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.lms.l10n.LmsStrings
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.formatTwoDigits
import kotlinx.serialization.Serializable

/** 下载任务的共享模型（字段与 Room 表 `download_tasks` 逐列同名同序）。 */
@Serializable
data class DownloadTask(
    val id: Long = 0,
    val activityId: Int,
    val courseName: String,
    val activityTitle: String,
    /** "instructor" / "encoder" */
    val cameraType: String,
    val videoUrl: String,
    val audioSource: String,
    /** 本地文件路径 */
    val filePath: String,
    /** 总大小（字节），-1 = 未知 */
    val fileSize: Long,
    /** 已下载大小（字节） */
    val downloadedSize: Long,
    /** 见 [DownloadStatus]。 */
    val status: String,
    /** 创建时间戳（毫秒） */
    val createTime: Long,
    /** 完成时间戳（毫秒），null = 未完成 */
    val completeTime: Long? = null,
    /** 失败原因 */
    val errorMessage: String? = null,
    /** 实时下载速度（字节/秒） */
    val downloadSpeed: Long = 0,
) {
    /** 下载进度（0.0 ~ 1.0）。 */
    val progress: Float
        get() = if (fileSize > 0) downloadedSize.toFloat() / fileSize else 0f

    /** 用户友好的状态标签。 */
    val statusLabel: String
        get() {
            val s = LmsStrings.of(AppLocale.current)
            return when (status) {
                DownloadStatus.PENDING -> s.downloadStatusPending
                DownloadStatus.DOWNLOADING -> s.downloadStatusDownloading
                DownloadStatus.PAUSED -> s.downloadStatusPaused
                DownloadStatus.COMPLETED -> s.downloadStatusCompleted
                DownloadStatus.FAILED -> s.downloadStatusFailed
                DownloadStatus.CANCELLED -> s.downloadStatusCancelled
                else -> status
            }
        }

    /** 是否活跃（正在下载、已暂停或等待中）。 */
    val isActive: Boolean
        get() = status == DownloadStatus.DOWNLOADING ||
            status == DownloadStatus.PAUSED ||
            status == DownloadStatus.PENDING
}

/** 任务状态的字符串取值（直接落库，不能改）。 */
object DownloadStatus {
    const val PENDING = "pending"
    const val DOWNLOADING = "downloading"
    const val PAUSED = "paused"
    const val COMPLETED = "completed"
    const val FAILED = "failed"
    const val CANCELLED = "cancelled"
}

/** 下载进度数据类（[DownloadManager.progressFlow] 的事件）。 */
data class DownloadProgress(
    val taskId: Long,
    val downloadedBytes: Long,
    val totalBytes: Long,
    /** 0.0 ~ 1.0 */
    val progress: Float,
    /** 见 [DownloadStatus]。 */
    val status: String,
)

/** 一条待下载的视频。 */
data class DownloadItem(
    /** "instructor" / "encoder"，用于命名与分类 */
    val cameraType: String,
    /** 可直接 GET 的视频地址；HLS(m3u8) 不受支持，调用方需自行排除 */
    val url: String,
)

fun LmsReplayVideo.toDownloadItem(key: String? = fileDownloadUrl): DownloadItem? =
    key?.let { DownloadItem(if (label.contains("instructor", true)) "instructor" else "encoder", it) }

fun List<DownloadTask>.replayDownloadStates(activityId: Int): Map<String, String> =
    filter { it.activityId == activityId }.sortedBy(DownloadTask::createTime)
        .associate { replayDownloadKey(it.videoUrl) to it.status }

/** 下载统计信息。 */
data class DownloadStats(
    val downloadingCount: Int,
    val completedCount: Int,
    val activeCount: Int,
)

/** 下载目录信息弹窗里要显示的两样东西 —— 各端事实不同，所以由宿主填（见 [DownloadManagerScreen]）。 */
data class DownloadDirInfo(
    val filesLocation: String,
    val notes: List<String>,
)

/** 一条「文件类下载」（成绩单 / 思源课件 / 资料站文件） */
@Serializable
data class DownloadedFile(
    val name: String,
    val mimeType: String,
    val uri: String,
    val savedAt: Long,
    val category: String = CATEGORY_LMS,
    /**
     * 文件大小（字节）；0 = 这一端的登记里没有这一项。
     *
     * 思源学堂那边靠「同名 + 同大小」判断「这份资料是不是已经下过了」（见 `LmsUploadMatch`）：
     * 只比文件名太松（同名不同内容是常事，比如老师把课件换成了新版），
     * 只比大小又认不出改过名的同一份。两个一起比才是「文件相同」。
     */
    val size: Long = 0,
    val zyxfFileId: Int? = null,
    /** Original attachment title if the save dialog required a different physical file name. */
    val lmsUploadName: String? = null,
) {
    /** 屏上分组用的一行小字。 */
    val categoryLabel: String
        get() {
            val s = LmsStrings.of(AppLocale.current)
            return when (category) {
                CATEGORY_TRANSCRIPT -> s.fileCategoryTranscript
                CATEGORY_LMS -> s.fileCategoryLms
                CATEGORY_ZYXF -> s.fileCategoryZyxf
                CATEGORY_OTHER -> s.fileCategoryOther
                else -> s.fileCategoryDownloaded
            }
        }

    companion object {
        const val CATEGORY_LMS = "lms"
        const val CATEGORY_TRANSCRIPT = "transcript"
        const val CATEGORY_OTHER = "other"

        /** 仲英学辅资料站下载的文件。与思源课件分开，它们来源和用途都不一样。 */
        const val CATEGORY_ZYXF = "zyxf"
    }
}

/** 时间戳 → `MM/dd HH:mm`（北京时间）。 */
internal fun formatDownloadTime(timestamp: Long): String {
    val at = campusDateTimeOf(timestamp)
    return "${formatTwoDigits(at.monthNumber)}/${formatTwoDigits(at.dayOfMonth)} ${formatTwoDigits(at.hour)}:${formatTwoDigits(at.minute)}"
}
