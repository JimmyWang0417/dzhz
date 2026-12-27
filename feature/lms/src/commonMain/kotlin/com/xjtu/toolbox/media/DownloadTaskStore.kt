package com.xjtu.toolbox.media

/** 下载任务的持久化端口 —— [DownloadManager]（状态机 / 队列）只认这一组方法，「存在哪」由各端自己填。 */
interface DownloadTaskStore {

    /** 插入一条任务，返回自增主键。 */
    suspend fun insert(task: DownloadTask): Long

    /** 全表（创建时间倒序）。 */
    suspend fun getAll(): List<DownloadTask>

    suspend fun getById(id: Long): DownloadTask? = getAll().firstOrNull { it.id == id }

    /** 旧记录可能共用文件。清理前排除正在删除的任务。 */
    suspend fun hasOtherTaskAtPath(path: String, exceptId: Long): Boolean =
        getAll().any { it.id != exceptId && it.filePath == path }

    /** 旧表即使有重复编号，也要检查所有同号任务。 */
    suspend fun isDownloading(id: Long): Boolean = getAll().any { it.id == id && it.status == DownloadStatus.DOWNLOADING }

    suspend fun existsByFilePath(path: String): Boolean = getAll().any { it.filePath == path }

    /** 活跃任务：`downloading` / `paused` / `pending`（创建时间倒序）。 */
    suspend fun getActiveTasks(): List<DownloadTask>

    /** 已完成任务（创建时间倒序）。 */
    suspend fun getCompletedTasks(): List<DownloadTask>

    suspend fun getDownloadingCount(): Int

    suspend fun getCompletedCount(): Int

    suspend fun getActiveCount(): Int

    /** 某个状态的任务（创建时间倒序）。启动时把残留的 `downloading` 置成 `paused` 用它。 */
    suspend fun getByStatus(status: String): List<DownloadTask>

    suspend fun deleteById(id: Long)

    /** 普通删除要保护同编号的所有下载中记录。允许重复编号的存储需原子地检查并删除。 */
    suspend fun deleteUnlessDownloading(id: Long): Boolean {
        if (isDownloading(id)) return false
        deleteById(id)
        return true
    }

    /** 删掉所有已完成任务的记录（**不动文件**）。 */
    suspend fun deleteCompleted()

    suspend fun updateStatus(id: Long, status: String, errorMessage: String? = null)

    suspend fun updateProgress(id: Long, downloadedSize: Long, fileSize: Long)

    /** Persist the latest checkpoint and its terminal or paused state together when supported. */
    suspend fun saveCheckpoint(id: Long, progress: DownloadProgress?, status: String, error: String?) {
        if (progress != null) updateProgress(id, progress.downloadedBytes, progress.totalBytes)
        updateStatus(id, status, error)
    }

    suspend fun updateSpeed(id: Long, speed: Long)

    /**
     * 同一个视频再排一次：沿用这一行，换上新地址（回放地址带签名，会过期），状态回到等待，进度和失败原因清零。
     * 文件路径不变——同一个视频只有一行、一个文件。
     */
    suspend fun requeue(id: Long, videoUrl: String)
}
