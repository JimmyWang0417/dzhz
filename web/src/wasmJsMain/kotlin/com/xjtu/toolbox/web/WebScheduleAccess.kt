@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.xjtu.toolbox.web

import com.xjtu.toolbox.schedule.CustomCourse
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.web.l10n.WebStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.js.JsAny

/** 卡住或离线时只读课表，不假定账号仍是上一次的。取消页面请求时不能把取消吞成离线。 */
internal suspend fun resolveScheduleOwner(lookup: suspend () -> WebScheduleOwner?): WebScheduleOwner? = try {
    withTimeoutOrNull(5_000) { lookup() }
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

/** 每个日程宿主只服务一次确认的身份。旧请求即使晚到，也不能让已失效的宿主重新可用。 */
internal class WebScheduleAccess(
    private val owner: WebScheduleOwner?,
    private val lookup: suspend () -> WebScheduleOwner?,
    private val onStale: (WebScheduleOwner?) -> Unit,
) {
    private val generation = serveIdentityGeneration
    private var active = true

    fun close() { active = false }

    fun current(): Boolean = active && generation == serveIdentityGeneration

    fun owns(accountId: String) = current() && accountId == owner?.key

    suspend fun verify() {
        val strings = WebStrings.current
        if (!current()) throw CancellationException(strings.scheduleAccessInvalidated)
        val fresh = resolveScheduleOwner(lookup)
        currentCoroutineContext().ensureActive()
        if (!current()) throw CancellationException(strings.scheduleAccessInvalidated)
        if (fresh == null || fresh.key != owner?.key) {
            close()
            onStale(fresh)
            throw CancellationException(strings.scheduleAccessAccountChanged)
        }
    }

    suspend fun beforeWrite(accountId: String) {
        if (accountId != owner?.key) throw CancellationException(WebStrings.current.scheduleAccessWrongOwner)
        verify()
    }
}

/** 普通编辑不经过旧版日程认领入口。把所有写操作都收在本地表的入口核对。 */
internal class WebCustomCourses(
    private val store: CustomCourseStore,
    private val access: WebScheduleAccess,
) : CustomCourseStore {
    override fun observeByTerm(accountId: String, termCode: String): Flow<List<CustomCourse>> =
        if (!access.owns(accountId)) flowOf(emptyList())
        else store.observeByTerm(accountId, termCode).map { if (access.owns(accountId)) it else emptyList() }

    override suspend fun getByTerm(accountId: String, termCode: String): List<CustomCourse> =
        if (access.owns(accountId)) store.getByTerm(accountId, termCode) else emptyList()

    override suspend fun getAll(accountId: String): List<CustomCourse> =
        if (access.owns(accountId)) store.getAll(accountId) else emptyList()

    override suspend fun getConflicts(
        accountId: String,
        termCode: String,
        dayOfWeek: Int,
        startSection: Int,
        endSection: Int,
    ): List<CustomCourse> = if (access.owns(accountId)) {
        store.getConflicts(accountId, termCode, dayOfWeek, startSection, endSection)
    } else emptyList()

    override suspend fun insert(course: CustomCourse): Long {
        access.beforeWrite(course.accountId)
        return store.insert(course)
    }

    override suspend fun saveTogether(
        courses: List<CustomCourse>,
        replacing: List<CustomCourse>,
        conflictsToReview: (List<CustomCourse>) -> List<CustomCourse>?,
    ): List<CustomCourse>? {
        val account = courses.first().accountId
        require(courses.all { it.accountId == account } && replacing.all { it.accountId == account })
        access.beforeWrite(account)
        return store.saveTogether(courses, replacing, conflictsToReview)
    }

    override suspend fun update(course: CustomCourse) {
        access.beforeWrite(course.accountId)
        store.update(course)
    }

    override suspend fun delete(course: CustomCourse) {
        access.beforeWrite(course.accountId)
        store.delete(course)
    }

    override suspend fun deleteByAccount(accountId: String) {
        access.beforeWrite(accountId)
        store.deleteByAccount(accountId)
    }
}

/** 只广播失效信号，不把账号、令牌或日程传给其他标签。 */
@JsFun("""() => {
    try { localStorage.setItem('dzhz.schedule.invalidate', Date.now() + '-' + Math.random()); } catch (_) {}
}""")
internal external fun notifyScheduleTabs()

/** storage 处理同源的其他标签，恢复时重新问服务端也能发现其他设备的切换和浏览器前进后退缓存。 */
@JsFun("""(reset) => {
    const resume = () => { if (!document.hidden) reset(false); };
    const changed = e => { if (e.key === 'dzhz.schedule.invalidate' || e.key === null) reset(true); };
    window.addEventListener('storage', changed);
    window.addEventListener('focus', resume);
    window.addEventListener('pageshow', resume);
    document.addEventListener('visibilitychange', resume);
    return () => {
        window.removeEventListener('storage', changed);
        window.removeEventListener('focus', resume);
        window.removeEventListener('pageshow', resume);
        document.removeEventListener('visibilitychange', resume);
    };
}""")
internal external fun watchScheduleTabs(reset: (changed: Boolean) -> Unit): JsAny

@JsFun("(stop) => stop()")
internal external fun unwatchScheduleTabs(stop: JsAny)
