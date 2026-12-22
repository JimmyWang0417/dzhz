package com.xjtu.toolbox.media

/** 一次传输请求 —— [DownloadEngine.download] 的参数。 */
data class DownloadRequest(
    val url: String,
    /**
     * 下完后的正式文件（含目录）。目录由 [DownloadFileSystem.ensureDirectory] 在排队时就建好。
     * 没下完的部分由执行器放在旁边的临时文件里续传，下完核对过大小才替换正式文件。
     */
    val filePath: String,
    /** 上次确认完整的正式文件字节数。非正数表示未知，不能据此复用已有文件。 */
    val expectedSize: Long = -1L,
)

/** 一次传输的结果。 */
data class DownloadOutcome(
    val downloadedBytes: Long,
    val totalBytes: Long,
)

/**
 * 执行器端口：[DownloadManager] 管排队 / 状态 / 进度，本端负责把字节写到本地文件。
 *
 * 约定：断点续传的起点由执行器从自己的临时文件认，不由调用方传；协程被取消时要尽快停下并关掉网络请求，
 * 抛 `CancellationException` 而不是 IO 异常（调用方据此区分「暂停」和「失败」）。
 */
interface DownloadEngine {

    suspend fun download(
        request: DownloadRequest,
        /** (已下载字节, 总字节)，总字节 -1 = 未知。 */
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): DownloadOutcome

    /** 丢掉 [filePath] 对应的没下完的临时文件（取消、删除任务时调；正式文件由 [DownloadFileSystem] 删）。 */
    suspend fun discardPartial(filePath: String) {}
}

/** 落盘端口：下载目录的根部、建目录、读文件大小、删文件。 */
interface DownloadFileSystem {

    /** 回放视频的保存根目录（屏上「保存位置」那一行、以及每个任务的 `filePath` 都从它拼）。 */
    val downloadRoot: String

    /** 建出 [path] 及父目录。 */
    suspend fun ensureDirectory(path: String): Boolean

    /** 文件现有字节数；不存在 = 0（断点续传的起点）。 */
    suspend fun fileSize(path: String): Long

    /** 仅可自动清理当前账号独占目录内、已明确请求删除的下载文件。 */
    fun ownsPrivateDownload(path: String): Boolean = false

    /** 删掉一个文件（不存在算成功）。 */
    suspend fun deleteFile(path: String): Boolean
}
