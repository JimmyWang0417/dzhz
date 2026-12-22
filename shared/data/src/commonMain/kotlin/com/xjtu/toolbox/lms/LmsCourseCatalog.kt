package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.encodeUrlComponent
import com.xjtu.toolbox.util.safeBoolean
import com.xjtu.toolbox.util.safeInt
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/** The course list uses an empty JSON POST. Keep a failed or malformed response
 * distinct from a valid empty list. The dashboard also needs non-course todos. */
internal class LmsOverview(
    private val get: suspend (String) -> JsonObject?,
    private val postJson: suspend (String, String) -> JsonObject,
    private val invalid: (String) -> Nothing,
) {
    suspend fun courses() = parseLmsCourses(postJson(LMS_MY_COURSES_PATH, ""), invalid)

    suspend fun todos() = parseLmsTodos(get(LMS_TODOS_PATH) ?: throw RuntimeException("获取待办失败"))
}

/** APK course outline queries and classification. The clients supply only the authenticated GET. */
internal class LmsCourseCatalog(private val get: suspend (String) -> JsonObject?) {
    suspend fun activities(courseId: Int): List<LmsActivity>? =
        get(LmsPath.ACTIVITIES.path(courseId))?.arr("activities")
            ?.mapNotNull { row ->
                val data = row.safeObject() ?: return@mapNotNull null
                runCatching { extractActivityBrief(data) }.getOrNull()
            }

    suspend fun outline(courseId: Int): LmsCourseOutline {
        val fetched = activities(courseId)
        val base = fetched.orEmpty()
        /** 某一栏拉不到就退回按类型归栏；取消照常往上抛。 */
        suspend fun tab(name: String, fetch: suspend () -> List<JsonObject>): List<JsonObject>? = try {
            fetch()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (switched: AccountSwitchedException) {
            throw switched
        } catch (_: Exception) {
            Log.w(LMS_API_LOG_TAG, "课程分栏 $name 未返回，按活动类型归类")
            null
        }
        val exams = tab("exams") { pagedItems(LmsPath.EXAMS.path(courseId), "exams") }
        val coursewares = tab("coursewares") {
            pagedItems(LmsPath.COURSEWARES.path(courseId), "activities",
                "conditions" to """{"category":"all","itemsSortBy":{"predicate":"chapter","reverse":false}}""")
        }
        val homeworks = tab("homework-activities") { pagedItems(LmsPath.HOMEWORKS.path(courseId), "homework_activities") }

        val baseIds = base.mapTo(HashSet()) { it.id }
        val examActivities = exams.orEmpty().map { o ->
            extractActivityBrief(o).let { a ->
                a.copy(id = lmsExamActivityId(a.id), type = LmsActivityType.EXAM, typeValue = a.typeValue.ifEmpty { LmsActivityType.EXAM.value })
            }
        }
        // 分栏接口里有、活动列表里没有的也收进来
        val extra = (coursewares.orEmpty() + homeworks.orEmpty()).map(::extractActivityBrief)
            .filter { it.id !in baseIds }.distinctBy { it.id }
        val all = base + examActivities + extra
        val byType = lmsCategoriesByType(all).associate { it.key to it.activityIds }

        val claimed = HashMap<String, List<Int>>()
        claimed[LmsCategoryKeys.COURSEWARE] = coursewares?.map { it.get("id").safeInt() } ?: byType[LmsCategoryKeys.COURSEWARE].orEmpty()
        claimed[LmsCategoryKeys.HOMEWORK] = homeworks?.map { it.get("id").safeInt() } ?: byType[LmsCategoryKeys.HOMEWORK].orEmpty()
        claimed[LmsCategoryKeys.EXAM] = if (exams != null) examActivities.map { it.id } else byType[LmsCategoryKeys.EXAM].orEmpty()
        claimed[LmsCategoryKeys.FORUM] = byType[LmsCategoryKeys.FORUM].orEmpty()
        claimed[LmsCategoryKeys.QUESTIONNAIRE] = byType[LmsCategoryKeys.QUESTIONNAIRE].orEmpty()

        // 直播栏要客户端给类型：把还没认领的那些类型交给学校，它认的就是直播
        val taken = claimed.values.flatten().toHashSet()
        val rest = all.filter { it.id !in taken }
        val restTypes = rest.map { it.typeValue }.filter { it.isNotEmpty() }.distinct()
        claimed[LmsCategoryKeys.LIVE] = if (restTypes.isEmpty()) emptyList() else tab("live-activities") {
            pagedItems(LmsPath.LIVE.path(courseId), "items", *restTypes.map { "types[]" to it }.toTypedArray())
        }?.map { it.get("id").safeInt() } ?: byType[LmsCategoryKeys.LIVE].orEmpty()
        val liveTaken = claimed.getValue(LmsCategoryKeys.LIVE).toHashSet()
        claimed[LmsCategoryKeys.OTHER] = rest.map { it.id }.filter { it !in liveTaken }

        val ids = all.mapTo(HashSet()) { it.id }
        val categories = LmsCategoryKeys.ORDER.mapNotNull { key ->
            claimed[key]?.filter { it in ids }?.distinct()?.takeIf { it.isNotEmpty() }?.let { LmsCategory(key, it) }
        }
        val submitted = homeworks.orEmpty().associate { o ->
            o.get("id").safeInt() to (o.get("submitted").safeBoolean() || o.get("user_submit_count").safeInt() > 0)
        }
        // 活动列表和作业栏都没拿到：作业可能一条都没收进来，标出来，别让上面当成「都交了」
        return LmsCourseOutline(all, categories, submitted, homeworkComplete = fetched != null || homeworks != null)
    }

    private suspend fun pagedItems(path: String, key: String, vararg query: Pair<String, String>): List<JsonObject> {
        val extra = query.joinToString("") { (name, value) ->
            "&${encodeUrlComponent(name)}=${encodeUrlComponent(value)}"
        }
        val rows = mutableListOf<JsonObject>()
        for (page in 1..MAX_PAGES) {
            val data = get("$path?page=$page&page_size=$PAGE_SIZE$extra") ?: error("学堂分栏无响应")
            val items = data.arr(key) ?: error("学堂分栏缺少 $key")
            items.mapNotNullTo(rows) { it.safeObject() }
            if (items.isEmpty() || page >= data["pages"].safeInt(1)) break
        }
        return rows
    }

    private companion object {
        const val PAGE_SIZE = 100
        const val MAX_PAGES = 50
    }
}
