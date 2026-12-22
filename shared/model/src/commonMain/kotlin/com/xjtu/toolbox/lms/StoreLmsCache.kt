package com.xjtu.toolbox.lms

import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.readAs
import com.xjtu.toolbox.schedule.writeAs
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** 课程 / 活动 / 公告列表落在按账号的 JSON 缓存里；键名不能改（老缓存靠它命中）。 */
class StoreLmsCache(
    private val store: ScheduleCacheStore,
    private val io: CoroutineContext = EmptyCoroutineContext,
) : LmsCacheStore {

    override suspend fun readTodos(): List<LmsTodo>? = read(TODOS_KEY, TODOS_TTL_MS)
    override suspend fun writeTodos(todos: List<LmsTodo>) = write(TODOS_KEY, todos)

    override suspend fun readCourses(): List<LmsCourseSummary>? = read(COURSES_KEY)

    override suspend fun writeCourses(courses: List<LmsCourseSummary>) = write(COURSES_KEY, courses)

    override suspend fun readActivities(courseId: Int): List<LmsActivity>? =
        read<List<LmsActivity>>(ACTIVITIES_KEY_PREFIX + courseId)?.map(::offlineActivity)

    override suspend fun writeActivities(courseId: Int, activities: List<LmsActivity>) =
        write(ACTIVITIES_KEY_PREFIX + courseId, activities.map(::offlineActivity))

    override suspend fun readOutline(courseId: Int): LmsCourseOutline? =
        read<LmsCourseOutline>(OUTLINE_KEY_PREFIX + courseId)?.let { it.copy(activities = it.activities.map(::offlineActivity)) }

    override suspend fun writeOutline(courseId: Int, outline: LmsCourseOutline) =
        write(OUTLINE_KEY_PREFIX + courseId, outline.copy(activities = outline.activities.map(::offlineActivity)))

    private fun offlineActivity(activity: LmsActivity) = activity.copy(
        replayVideos = emptyList(),
        replayDownloadUrls = emptyList(),
        liveReplayVideos = emptyList(),
        liveStreams = emptyList(),
    )

    override suspend fun readBulletins(courseId: Int): List<LmsBulletin>? = read(BULLETINS_KEY_PREFIX + courseId)

    override suspend fun writeBulletins(courseId: Int, bulletins: List<LmsBulletin>) =
        write(BULLETINS_KEY_PREFIX + courseId, bulletins)

    /**
     * 「作业交没交」的结论，TTL 比列表短得多：它只用来首屏先画出「已提交」，实时结论永远由
     * `syncSubmitted` 现查覆盖；过期久了反而会在老师撤掉提交后让人以为还交着。
     * 键存成字符串：int 键的 map 在各端的序列化器不一样，显式转一次更稳。
     */
    override suspend fun readSubmitted(): Map<Int, Boolean>? =
        read<Map<String, Boolean>>(SUBMITTED_KEY, SUBMITTED_TTL_MS)
            ?.mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to v } }
            ?.toMap()

    override suspend fun writeSubmitted(byId: Map<Int, Boolean>) =
        write(SUBMITTED_KEY, byId.mapKeys { it.key.toString() })

    private suspend inline fun <reified T> read(key: String, ttlMs: Long = TERM_TTL_MS): T? =
        withContext(io) { store.readAs<T>(key, ttlMs) }

    private suspend inline fun <reified T> write(key: String, value: T) =
        withContext(io) { store.writeAs(key, value) }

    companion object {
        internal fun isActivitySnapshotKey(key: String): Boolean =
            listOf(ACTIVITIES_KEY_PREFIX, OUTLINE_KEY_PREFIX).any { prefix ->
                key.startsWith(prefix) && key.removePrefix(prefix).toIntOrNull() != null
            }

        /** Preserve the original JSON shape and fields from newer clients during migration. */
        internal fun withoutTemporaryMedia(key: String, payload: JsonElement): JsonElement {
            fun cleanActivities(value: JsonElement): JsonElement = if (value is JsonArray) {
                JsonArray(value.map { activity ->
                    if (activity is JsonObject) JsonObject(activity - TEMPORARY_MEDIA_FIELDS) else activity
                })
            } else value

            return when {
                key.startsWith(ACTIVITIES_KEY_PREFIX) -> cleanActivities(payload)
                payload is JsonObject && payload["activities"] != null ->
                    JsonObject(payload + ("activities" to cleanActivities(payload.getValue("activities"))))
                else -> payload
            }
        }

        private val TEMPORARY_MEDIA_FIELDS = setOf("replayVideos", "replayDownloadUrls", "liveReplayVideos", "liveStreams")

        /** Only the list snapshots produced by this cache belong in persistent mobile storage. */
        fun isSnapshotKey(key: String): Boolean = when (key) {
            TODOS_KEY, COURSES_KEY, SUBMITTED_KEY -> true
            else -> COURSE_PREFIXES.any { prefix ->
                key.startsWith(prefix) && key.removePrefix(prefix).toIntOrNull() != null
            }
        }

        private const val TODOS_KEY = "lms_school_todos"
        private const val TODOS_TTL_MS = 24L * 60 * 60 * 1000
        private const val COURSES_KEY = "lms_courses"
        private const val ACTIVITIES_KEY_PREFIX = "lms_activities_"
        private const val BULLETINS_KEY_PREFIX = "lms_bulletins_"
        private const val OUTLINE_KEY_PREFIX = "lms_outline_"
        private const val SUBMITTED_KEY = "lms_submitted"
        private const val SUBMITTED_TTL_MS = 7L * 24 * 60 * 60 * 1000L
        private val COURSE_PREFIXES = listOf(ACTIVITIES_KEY_PREFIX, BULLETINS_KEY_PREFIX, OUTLINE_KEY_PREFIX)
        private const val TERM_TTL_MS = com.xjtu.toolbox.schedule.ScheduleCache.TERM_TTL_MS
    }
}
