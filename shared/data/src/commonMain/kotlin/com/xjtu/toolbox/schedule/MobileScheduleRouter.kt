// l10n-ignore-file
package com.xjtu.toolbox.schedule

import kotlinx.serialization.json.decodeFromJsonElement
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.jsonArray
import com.xjtu.toolbox.attendance.KqTimetableRow
import kotlinx.coroutines.*

private const val TAG = "ScheduleSource"

internal interface AlternateSchedules {
    suspend fun attendance(userInitiated: Boolean): List<PortalTerm>
    suspend fun classroom(term: String, userInitiated: Boolean): List<CourseItem>
}


internal object MobileScheduleRouter {
    suspend fun fetch(
        jwxt: JwxtScheduleSource,
        termCode: String,
        sources: AlternateSchedules?,
        userInitiated: Boolean,
        isCurrent: () -> Boolean,
        source: ScheduleSource = ScheduleSource.of(),
        // 后台任务没有前台的 AccountContext，只读指定账号的上次来源，不写前台记录。
        readOnlyOwner: String? = null,
    ): ServedSchedule = withContext(Dispatchers.IO) {
        val epoch = AccountContext.switchEpoch
        val suffix = AccountContext.safeSuffix()
        suspend fun checkOwner() {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (epoch != AccountContext.switchEpoch || suffix != AccountContext.safeSuffix()) {
                throw com.xjtu.toolbox.auth.AccountSwitchedException("")
            }
        }
        suspend fun serve(actual: ScheduleSource, result: SourceSchedule): ServedSchedule {
            checkOwner()
            // 这学期调过课、这次却没取到调停课记录：手上是没调过课的原样，报错让调用方留着上次的课表
            val ownerSuffix = readOnlyOwner?.let(AccountContext::scheduleSuffix) ?: suffix
            if (result.changesMissing && readChanges(termCode, ownerSuffix).isNotEmpty()) {
                throw ScheduleChangesMissing(result.courses)
            }
            if (readOnlyOwner == null && isCurrent()) {
                keyValueStore(PREFS_SERVED + suffix).putString(KEY_SERVED, actual.key)
                if (!result.changesMissing) rememberChanges(termCode, result.changes, suffix)
            }
            return ServedSchedule(result.courses, actual.key)
        }

        if (source == ScheduleSource.JWXT || sources == null) return@withContext serve(ScheduleSource.JWXT, jwxt.schedule(termCode))

        val alternative = try {
            when (source) {
                ScheduleSource.ATTENDANCE -> fromAttendance(jwxt, sources, termCode, userInitiated)
                ScheduleSource.JS -> fromJs(jwxt, sources, termCode, userInitiated)
                ScheduleSource.JWXT -> null
            }
        } catch (e: com.xjtu.toolbox.auth.AccountSwitchedException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            checkOwner()
            // 这个源以前拿到过课表：报错让调用方留着上次的，别拿教务覆盖（教务没有调休日之类的安排）
            val previous = if (readOnlyOwner == null) servedSource() else {
                val ownerSuffix = AccountContext.scheduleSuffix(readOnlyOwner)
                ScheduleSource.fromKey(keyValueStore(PREFS_SERVED + ownerSuffix).getString(KEY_SERVED))
            }
            if (previous == source) {
                Log.w(TAG, "${source.label}取课表失败，保留上次的")
                throw kotlinx.io.IOException("${source.label}暂时连不上", e)
            }
            Log.w(TAG, "${source.label}取课表失败，退回教务")
            null
        }

        // 空列表也算没取到：整学期一节课都没有几乎只会是查错了学期，
        // 而教务对同一个学期真没课时也返回空，退过去不会把有课变成没课。
        checkOwner()
        val usable = alternative?.takeIf { it.courses.isNotEmpty() }
        if (usable == null) return@withContext serve(ScheduleSource.JWXT, jwxt.schedule(termCode))
        return@withContext serve(source, usable)
    }

    /**
     * 最近一次课表**实际**来自哪个系统。
     *
     * 与用户在设置里选的那个未必相同：选了考勤但这次退回了教务，数据形状就是教务的。
     * [ScheduleDiff] 按这个值分开存快照，否则退回的那一次会把每门课都报成"变了"。
     */
    fun servedSource(): ScheduleSource =
        ScheduleSource.fromKey(prefs(PREFS_SERVED).getString(KEY_SERVED))

    /** 这两份记录随账号走：换账号后别拿上一个人的来源和调课理由去比。 */
    private fun prefs(name: String): KeyValueStore =
        keyValueStore(name + AccountContext.safeSuffix())

    private const val PREFS_SERVED = "schedule_source"
    private const val KEY_SERVED = "served"

    /**
     * 这学期最近一次拉到的调课/停课/补课记录。只有教务给；别的源服务时写空表，
     * 免得拿上一份记录去对不相干的课表。
     */
    fun changeEvents(termCode: String): List<ScheduleChangeEvent> = readChanges(termCode, AccountContext.safeSuffix())

    /** 工具固定读取发起查询的账号。老文件名可能把 a-b 和 a_b 合并，归属不明时省略附注。 */
    fun changeEvents(termCode: String, accountId: String): List<ScheduleChangeEvent> {
        val suffix = AccountContext.scheduleSuffix(accountId)
        if (accountId.isBlank() || suffix != AccountContext.suffixFor(accountId)) return emptyList()
        return readChanges(termCode, suffix)
    }

    private fun readChanges(termCode: String, suffix: String): List<ScheduleChangeEvent> {
        if (termCode.isBlank()) return emptyList()
        val json = keyValueStore(PREFS_CHANGES + suffix).getString(termCode) ?: return emptyList()
        // 逐条解码：缺了 kind 的条目单独丢掉，不连累整份
        return runCatching { AppJson.parseToJsonElement(json).jsonArray }.getOrNull().orEmpty()
            .mapNotNull { runCatching { AppJson.decodeFromJsonElement<ScheduleChangeEvent>(it) }.getOrNull() }
    }

    private fun rememberChanges(termCode: String, events: List<ScheduleChangeEvent>, suffix: String) {
        if (termCode.isBlank()) return
        val prefs = keyValueStore(PREFS_CHANGES + suffix)
        if (events.isEmpty()) prefs.remove(termCode) else prefs.putString(termCode, AppJson.encodeToString(events))
    }
    private const val PREFS_CHANGES = "schedule_changes"

    /**
     * 考勤课表源：读考勤门户的本研合并课表（见 [KqPortal]），本科、研究生两侧的课拼在一起。
     * 门户只给当前学期，对不上就走教务。
     *
     * 先登考勤站点：门户会话要靠它刚建立的统一认证登录态免密换来，校外还要它的 WebVPN 网关会话。
     */
    private suspend fun fromAttendance(
        jwxt: JwxtScheduleSource,
        sources: AlternateSchedules,
        termCode: String,
        userInitiated: Boolean,
    ): SourceSchedule? {
        // 门户只给当前学期：先比学期再登录。先登录的话，翻历史学期时考勤一登不上就整页报错，
        // 不会退回教务（#1025）。教务问不到当前学期时照旧往下走，由门户的学期来判
        val current = try {
            jwxt.currentTerm()
        } catch (e: com.xjtu.toolbox.auth.AccountSwitchedException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (current != null && !sameTerm(termCode, current)) {
            Log.d(TAG, "考勤门户只给当前学期，要查的是 $termCode，走教务")
            return null
        }
        val sides = sources.attendance(userInitiated).filter { sameTerm(it.termCode, termCode) }
        if (sides.isEmpty()) {
            Log.d(TAG, "考勤门户的当前学期不是 $termCode，走教务")
            return null
        }
        return SourceSchedule(KqTimetableRow.toCourses(sides.flatMap { it.rows }))
    }

    /**
     * 智慧教室平台课表源。接口按学期代码查，但没验证过历史学期会不会把当前学期的课当成别的学期返回，
     * 所以只在要查的就是教务的当前学期时用它。
     */
    private suspend fun fromJs(
        jwxt: JwxtScheduleSource,
        sources: AlternateSchedules,
        termCode: String,
        userInitiated: Boolean,
    ): SourceSchedule? {
        if (!sameTerm(termCode, jwxt.currentTerm())) {
            Log.d(TAG, "智慧教室平台只用于当前学期，要查的是 $termCode，走教务")
            return null
        }
        return SourceSchedule(sources.classroom(termCode, userInitiated))
    }

    /**
     * 两个学期标识是不是同一个学期。
     *
     * 考勤系统的学期名是 `2025-2026-2`，教务的学期代码也是 `2025-2026-2`，但两边
     * 偶有全角连字符、前后空格之类的差别。抽成纯数字再比，与 `CourseLinks` 对齐考勤
     * 学期时用的是同一个办法。
     */
    private fun sameTerm(a: String, b: String): Boolean {
        val left = a.filter { it.isDigit() }
        val right = b.filter { it.isDigit() }
        return left.isNotEmpty() && left == right
    }
}
