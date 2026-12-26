package com.xjtu.toolbox.inbox

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.rowEditorFor
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.longOrNull
import com.xjtu.toolbox.platform.ProcessSnapshotStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.platform.synchronizedBlock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.singletonState
import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlinx.datetime.atStartOfDayIn

/**
 * 收纳里的一条。待办和消息共用：待办以学校或别处的状态为准，办完挪进「已完成」；消息按已读和保留期管理。
 *
 * [category] 是开关粒度：我们自己的提醒用 [InboxCategories] 里的固定 key，学校消息按来源自动生成。
 * [route] 是 [com.xjtu.toolbox.nav.AppRoute.id]，外链也用 `browser?url=` 形式存。
 */
@Serializable
data class InboxItem(
    val id: String,
    val category: String,
    val source: String,
    val title: String,
    val body: String = "",
    val time: Long = 0L,
    val route: String? = null,
    /** 到点就不再显示（作业截止、预约开始），0 表示不过期。 */
    val expiresAt: Long = 0L,
    /**
     * 过了 [expiresAt] 也不消失，留到办完或删除（用户自己建的待办）。[expiresAt] 此时只当截止时间用：
     * 排序、「24 小时内截止」「已逾期」分组都靠它。也不受消息保留期约束。
     */
    val sticky: Boolean = false,
    /**
     * 用户自选的图标色（ARGB）。null = 用 [InboxCategories.argb] 给这一类的默认色。
     *
     * 只有「自建待办」会填：收纳里的其他条目都是学校 / 思源那边的投影，没有可挑色的地方。
     */
    val colorArgb: Int? = null,
    /** 开始后才进入待办；0 表示立即可见。 */
    val availableAt: Long = 0L,
    /** 自建的作业所属科目：图标取那门课的颜色，和思源学堂作业一样。 */
    val course: String? = null,
) {
    /** 按哪门课上色：思源学堂作业是来源，自建作业是 [course]；null = 不按课程上色。 */
    val colorCourse: String? get() = if (category == InboxCategories.LMS) source else course
}

/** 办完（或被用户忽略）的待办，灰着留 [InboxRules.FINISHED_KEEP_MS]。 */
@Serializable
data class FinishedTodo(val item: InboxItem, val at: Long, val ignored: Boolean = false)

@Serializable
data class InboxData(
    val messages: List<InboxItem> = emptyList(),
    /** 按分类整块替换：每个来源刷新时给出自己当前的全部待办。 */
    val todos: Map<String, List<InboxItem>> = emptyMap(),
    /** 旧版的已读集合，只用来读老数据，加载时换成 [readAt]。 */
    val read: Set<String> = emptySet(),
    /** 消息 id → 读的时刻：读过的变灰，[InboxRules.FINISHED_KEEP_MS] 后不再显示。 */
    val readAt: Map<String, Long> = emptyMap(),
    /** 看过的待办：首页红点只算没看过的。 */
    val seenTodos: Set<String> = emptySet(),
    /** 用户忽略的待办：来源还报着也不再进列表。 */
    val ignored: Set<String> = emptySet(),
    val finished: List<FinishedTodo> = emptyList(),
    /** 用户关掉的分类；默认全开，所以只记关掉的。 */
    val off: Set<String> = emptySet(),
    /**
     * 用户给某条待办标的重要程度：待办 id → 级别（见 [InboxRules.IMPORTANCE_*]）。
     *
     * 和 [ignored] 一样是「对某条待办的本地标注」，不跟着来源走：学校明天重新推一遍
     * 同一条待办，标过的级别还在。**不参与排序**，只决定列表里的角标和通知的措辞。
     */
    val importance: Map<String, Int> = emptyMap(),
    val schoolFetchedAt: Long = 0L,
    /** 已经由小岱冒过泡的消息，不重复念。 */
    val bubbled: Set<String> = emptySet(),
    /** 用户滑掉的消息：来源再推同一条也不再显示，过了保留期随消息一起丢。 */
    val cleared: Set<String> = emptySet(),
    /** 列表项左右滑做什么。 */
    val swipe: InboxSwipeSettings = InboxSwipeSettings(),
    /** 用户置顶的消息分类：这几类单列一组排在最前面。 */
    val pinned: Set<String> = emptySet(),
)

/** 列表项滑动可选的动作。存的是 [key]：改字面、加动作都不影响老数据。 */
enum class InboxSwipeAction(val key: String, val label: String) {
    NONE("none", "不操作"),
    COMPLETE("complete", "完成"),
    DELETE("delete", "删除"),
    IGNORE("ignore", "忽略"),
    CLEAR("clear", "清除"),
    READ("read", "标为已读");

    companion object {
        fun of(key: String): InboxSwipeAction = entries.firstOrNull { it.key == key } ?: NONE
    }
}

/** 三种条目各自能选的滑动动作：自建待办能完成、删除；学校和各系统推来的待办只能忽略；消息能清除或标已读。 */
enum class InboxSwipeKind(val label: String, val choices: List<InboxSwipeAction>) {
    SELF("我的待办", listOf(InboxSwipeAction.NONE, InboxSwipeAction.COMPLETE, InboxSwipeAction.DELETE)),
    TODO("作业等其他待办", listOf(InboxSwipeAction.NONE, InboxSwipeAction.IGNORE)),
    MESSAGE("消息", listOf(InboxSwipeAction.NONE, InboxSwipeAction.CLEAR, InboxSwipeAction.READ)),
}

/**
 * 左滑（手指往左）、右滑各做什么，按 [InboxSwipeKind] 分开配。
 * 默认：自建待办右滑删除、左滑完成；其他待办两边都是忽略；消息两边都是清除。
 */
@Serializable
data class InboxSwipeSettings(
    val selfLeft: String = InboxSwipeAction.COMPLETE.key,
    val selfRight: String = InboxSwipeAction.DELETE.key,
    val todoLeft: String = InboxSwipeAction.IGNORE.key,
    val todoRight: String = InboxSwipeAction.IGNORE.key,
    val messageLeft: String = InboxSwipeAction.CLEAR.key,
    val messageRight: String = InboxSwipeAction.CLEAR.key,
) {
    /** 这一类往这一边滑做什么；存的值不在这一类的可选项里（手改过数据之类）就当不操作。 */
    fun actionOf(kind: InboxSwipeKind, left: Boolean): InboxSwipeAction {
        val key = when (kind) {
            InboxSwipeKind.SELF -> if (left) selfLeft else selfRight
            InboxSwipeKind.TODO -> if (left) todoLeft else todoRight
            InboxSwipeKind.MESSAGE -> if (left) messageLeft else messageRight
        }
        return InboxSwipeAction.of(key).takeIf { it in kind.choices } ?: InboxSwipeAction.NONE
    }

    fun with(kind: InboxSwipeKind, left: Boolean, action: InboxSwipeAction): InboxSwipeSettings = when (kind) {
        InboxSwipeKind.SELF -> if (left) copy(selfLeft = action.key) else copy(selfRight = action.key)
        InboxSwipeKind.TODO -> if (left) copy(todoLeft = action.key) else copy(todoRight = action.key)
        InboxSwipeKind.MESSAGE -> if (left) copy(messageLeft = action.key) else copy(messageRight = action.key)
    }
}

/** 同类消息折叠后的一组：只显示最新一条。 */
data class InboxGroup(val latest: InboxItem, val ids: List<String>, val unread: Boolean) {
    val count get() = ids.size
}

data class InboxCategory(val key: String, val label: String)

object InboxCategories {
    const val SCHOOL_TODO = "todo.school"
    const val BOOKING = "todo.booking"
    const val LMS = "todo.lms"
    const val COUPON = "todo.coupon"
    const val JUDGE = "todo.judge"
    const val LIBRARY = "todo.library"
    /** 用户自己建的待办，见 [SelfTodo]。 */
    const val SELF = "todo.self"
    const val GRADE = "msg.grade"
    const val SCHEDULE = "msg.schedule"
    const val ATTENDANCE = "msg.attendance"
    const val NOTICE = "msg.notice"
    const val BULLETIN = "msg.bulletin"
    const val COMMUNITY = "msg.community"
    /** 校园卡余额低于阈值。 */
    const val CAMPUS_CARD = "msg.campus_card"
    /** 小岱的主动简报与定时任务结果。 */
    const val PIDAI = "msg.pidai"
    private const val SCHOOL_PREFIX = "school:"

    val todos = listOf(
        InboxCategory(SELF, "我的待办"),
        InboxCategory(SCHOOL_TODO, "学校事务中心"),
        InboxCategory(BOOKING, "预约中心 / 校车预约"),
        InboxCategory(LIBRARY, "图书馆座位签到 / 返回"),
        InboxCategory(LMS, "思源学堂作业 / 测试截止"),
        InboxCategory(COUPON, "加餐券"),
        InboxCategory(JUDGE, "评教未完成"),
    )
    val messages = listOf(
        InboxCategory(GRADE, "新成绩"),
        InboxCategory(SCHEDULE, "调课 / 停课"),
        InboxCategory(ATTENDANCE, "考勤异常"),
        InboxCategory(NOTICE, "教务新通知"),
        InboxCategory(BULLETIN, "工具箱公告"),
        InboxCategory(COMMUNITY, "社区回复 / @我"),
        InboxCategory(CAMPUS_CARD, "校园卡余额不足"),
        InboxCategory(PIDAI, "小岱简报"),
    )

    fun school(label: String) = SCHOOL_PREFIX + label
    fun isSchool(key: String) = key.startsWith(SCHOOL_PREFIX)
    fun schoolLabel(key: String) = key.removePrefix(SCHOOL_PREFIX)

    /** 分类的显示名，和收纳设置里的开关同名。 */
    fun label(key: String): String =
        if (isSchool(key)) schoolLabel(key) else (todos + messages).firstOrNull { it.key == key }?.label ?: key

    /** 每类一个颜色（ARGB），收纳页图标和桌面小组件的色条共用。 */
    fun argb(category: String): Int = when (category) {
        SELF -> 0xFF22C55E
        SCHOOL_TODO -> 0xFF3B82F6
        BOOKING -> 0xFF14B8A6
        LIBRARY -> 0xFF0D9488
        LMS -> 0xFF8B5CF6
        COUPON -> 0xFFF97316
        JUDGE -> 0xFFEC4899
        GRADE -> 0xFFEAB308
        SCHEDULE -> 0xFF6366F1
        ATTENDANCE -> 0xFFEF4444
        NOTICE -> 0xFF10B981
        BULLETIN -> 0xFF0EA5E9
        COMMUNITY -> 0xFFF59E0B
        CAMPUS_CARD -> 0xFFEA580C
        PIDAI -> 0xFFA855F7
        else -> 0xFF64748B
    }.toInt()
}

/** 纯规则，不碰存储，便于单测。 */
object InboxRules {
    /** 没读的消息留多久。 */
    const val KEEP_MS = 30L * 24 * 60 * 60 * 1000
    /** 读过的消息、办完的待办灰着留多久。 */
    const val FINISHED_KEEP_MS = 7L * 24 * 60 * 60 * 1000

    /** 来源、标题相同的消息只显示最新一条；过期、被关掉的分类、读过超过 7 天的不显示。按最新时间倒序。 */
    fun groups(data: InboxData, now: Long): List<InboxGroup> =
        data.messages
            .filter { m -> showMessage(m, data, now) }
            .groupBy { it.category to it.title }
            .values
            .map { same ->
                val sorted = same.sortedByDescending { it.time }
                InboxGroup(sorted.first(), sorted.map { it.id }, sorted.first().id !in data.readAt)
            }
            .sortedByDescending { it.latest.time }

    /** 还没办的待办（忽略的除外），快截止的排前面。 */
    fun todos(data: InboxData, now: Long): List<InboxItem> =
        data.todos.filterKeys { it !in data.off }.values.flatten()
            .filter { showTodo(it, data, now) }
            .sortedWith(compareBy<InboxItem> { it.expiresAt.takeIf { e -> e > 0 } ?: Long.MAX_VALUE }.thenByDescending { it.time })

    /**
     * 重要程度：沿用滴答任务模型的 0/1/3/5（不是连续数，和 `SelfTodo.priority` 同一套取值）。
     *
     * 这里是**用户给收纳里某条待办贴的标签**（手建的和学校推来的都能贴），
     * 只决定列表角标与通知措辞，**不参与排序** —— 顺序一律看截止时间。
     */
    const val IMPORTANCE_NONE = 0
    const val IMPORTANCE_LOW = 1
    const val IMPORTANCE_MEDIUM = 3
    const val IMPORTANCE_HIGH = 5

    /** 一条待办的级别；没标过就是 [IMPORTANCE_NONE]。 */
    fun importanceOf(data: InboxData, id: String): Int = data.importance[id] ?: IMPORTANCE_NONE

    /** 改级别；选「普通」等于把标签摘掉。 */
    fun setImportance(data: InboxData, id: String, level: Int): InboxData =
        data.copy(importance = if (level == IMPORTANCE_NONE) data.importance - id else data.importance + (id to level))

    /** 级别的字面：角标和通知共用这一套措辞。 */
    fun importanceLabel(level: Int): String? = when (level) {
        IMPORTANCE_LOW -> "次要"
        IMPORTANCE_MEDIUM -> "重要"
        IMPORTANCE_HIGH -> "紧急"
        else -> null
    }

    /**
     * 过了截止多久，写成「已逾期 …」：一小时内报分钟，一天内报小时和分钟，再久报天数。
     * 不到一分钟算刚逾期，不写「0 分钟」。
     */
    fun overdueText(overdueMs: Long): String {
        val minutes = overdueMs / 60_000
        val hours = minutes / 60
        return when {
            minutes < 1 -> "刚刚逾期"
            minutes < 60 -> "已逾期 $minutes 分钟"
            hours < 24 -> if (minutes % 60 == 0L) "已逾期 $hours 小时" else "已逾期 $hours 小时 ${minutes % 60} 分钟"
            else -> "已逾期 ${hours / 24} 天"
        }
    }

    /** 最近办完或忽略的待办，新的在前。 */
    fun finished(data: InboxData, now: Long): List<FinishedTodo> =
        data.finished.filter { it.item.category !in data.off && now - it.at < FINISHED_KEEP_MS }.sortedByDescending { it.at }

    private fun showMessage(m: InboxItem, data: InboxData, now: Long): Boolean =
        m.category !in data.off && m.id !in data.cleared && visible(m, now) &&
            data.readAt[m.id].let { it == null || now - it < FINISHED_KEEP_MS }

    private fun showTodo(item: InboxItem, data: InboxData, now: Long): Boolean =
        item.availableAt <= now && visible(item, now) && item.id !in data.ignored

    /** 角标：未读的消息组 + 没看过的待办。看过还没办的不再催，列表里照常留着。 */
    fun badge(data: InboxData, now: Long): Int {
        val latest = mutableMapOf<Pair<String, String>, InboxItem>()
        for (item in data.messages) {
            if (!showMessage(item, data, now)) continue
            val key = item.category to item.title
            val previous = latest[key]
            // 与 groups 的稳定排序一致，同一时刻保留先出现的消息。
            if (previous == null || previous.time < item.time) latest[key] = item
        }
        var count = latest.values.count { it.id !in data.readAt }
        for ((category, items) in data.todos) {
            if (category !in data.off) count += items.count { showTodo(it, data, now) && it.id !in data.seenTodos }
        }
        return count
    }

    /**
     * 某个来源的待办整块换成 [items]。上次还在、这次没了、又没到截止的，就是办完了，挪进「已完成」；
     * 到点过期的不算办完，直接消失。办完的又冒出来（被退回之类）就从「已完成」拿掉。
     * 看过、忽略的记录只留还在的 id。调用方只在拉取成功时调用，拉取失败不会把待办误判成办完。
     */
    fun replaceTodos(data: InboxData, category: String, items: List<InboxItem>, now: Long): InboxData {
        val newIds = items.mapTo(HashSet()) { it.id }
        val vanished = data.todos[category].orEmpty().filter {
            it.id !in newIds && it.id !in data.ignored && (it.sticky || it.expiresAt == 0L || it.expiresAt > now)
        }
        val todos = data.todos + (category to items)
        val activeIds = todos.values.flatten().mapTo(HashSet()) { it.id }
        val finished = (data.finished.filter { it.ignored || it.item.id !in newIds } + vanished.map { FinishedTodo(it, now) })
            .filter { now - it.at < FINISHED_KEEP_MS }
        // 各种标注只留还在的 id：重要程度的标签跟着条目走，条目彻底消失（办完过完 7 天）才丢
        val keptIds = activeIds + finished.map { it.item.id }
        return data.copy(
            todos = todos,
            finished = finished,
            seenTodos = data.seenTodos.filterTo(HashSet()) { it in activeIds },
            ignored = data.ignored.filterTo(HashSet()) { it in activeIds },
            importance = data.importance.filterKeys { it in keptIds },
        )
    }

    /** 用户忽略一条待办：挪进「已完成」标成已忽略，来源还报着也不再进列表。 */
    fun ignore(data: InboxData, id: String, now: Long): InboxData {
        val item = data.todos.values.flatten().firstOrNull { it.id == id } ?: return data
        return data.copy(
            ignored = data.ignored + id,
            finished = data.finished.filter { it.item.id != id } + FinishedTodo(item, now, ignored = true),
        )
    }

    /** 撤销忽略：从「已完成」里拿掉那条已忽略的记录，来源还报着就回到待办。 */
    fun unignore(data: InboxData, id: String): InboxData = data.copy(
        ignored = data.ignored - id,
        finished = data.finished.filterNot { it.item.id == id && it.ignored },
    )

    /** 彻底移除一条待办（不进「已完成」）：自建待办被删除时用，避免和「完成 / 忽略」一样留在已完成列表里。 */
    fun dropTodo(data: InboxData, id: String): InboxData = data.copy(
        todos = data.todos.mapValues { (_, list) -> list.filter { it.id != id } },
        finished = data.finished.filter { it.item.id != id },
        seenTodos = data.seenTodos - id,
        ignored = data.ignored - id,
        importance = data.importance - id,
    )

    /** 滑掉消息：不再显示，同时记成已读，角标随之减掉。 */
    fun clear(data: InboxData, ids: Collection<String>, now: Long): InboxData = data.copy(
        cleared = data.cleared + ids,
        readAt = ids.filter { it !in data.readAt }.associateWith { now } + data.readAt,
    )

    /** 撤销清除：消息回到列表，已读状态还原成清除之前的 [readBefore]（清除前没读的重新算未读）。 */
    fun unclear(data: InboxData, ids: Collection<String>, readBefore: Map<String, Long>): InboxData = data.copy(
        cleared = data.cleared - ids.toSet(),
        readAt = data.readAt - ids.toSet() + readBefore.filterKeys { it in ids },
    )

    /** 老数据的已读集合换成带时刻的，读的时刻不知道就算现在。 */
    fun migrate(data: InboxData, now: Long): InboxData =
        if (data.read.isEmpty()) data
        else data.copy(readAt = data.read.associateWith { now } + data.readAt, read = emptySet())

    private fun visible(item: InboxItem, now: Long) =
        item.sticky || (item.expiresAt == 0L || item.expiresAt > now) && (item.expiresAt > 0L || now - item.time < KEEP_MS)

    /** 图书馆座位的签到、超时释放：几分钟就过期，座位状态在图书馆页随时能查，不收。借阅到期之类照收。 */
    fun isShortLived(source: String) = source == "图书馆预约系统" || "座位" in source

    /** 合并新消息：按 id 去重（重复推来的保留首次时间），丢掉保留期外的和不收的来源，已读集合只留还在的 id。 */
    fun merge(data: InboxData, incoming: List<InboxItem>, now: Long): InboxData {
        val byId = LinkedHashMap<String, InboxItem>()
        data.messages.forEach { byId[it.id] = it }
        incoming.forEach { n -> byId[n.id] = byId[n.id]?.let { n.copy(time = it.time) } ?: n }
        val kept = byId.values.filter { now - it.time < KEEP_MS && !(InboxCategories.isSchool(it.category) && isShortLived(it.source)) }
        val ids = kept.mapTo(HashSet()) { it.id }
        return data.copy(
            messages = kept,
            readAt = data.readAt.filterKeys { it in ids },
            bubbled = data.bubbled.filterTo(HashSet()) { it in ids },
            cleared = data.cleared.filterTo(HashSet()) { it in ids },
        )
    }

    /** 学校正文末尾括号里的落款，如「(公寓用电管理系统)」，拿来当来源名。 */
    fun signature(text: String): String? =
        Regex("""[(（]([^()（）]{2,24})[)）]\s*$""").find(text.trim())?.groupValues?.get(1)?.trim()

    fun plainText(html: String): String =
        html.replace(Regex("<br\\s*/?>|</p>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
            .lines().joinToString("\n") { it.trim() }.trim()

    /** 小岱推送在通知栏和收件箱里按纯文本显示：去掉模型偶尔带出的 Markdown 标记。 */
    fun markdownToPlain(md: String): String =
        md.lines().filterNot { it.trim().matches(Regex("""[-*_=|:\s]{3,}""")) }.joinToString("\n") { line ->
            line.trim()
                .replace(Regex("""^#{1,6}\s+"""), "")
                .replace(Regex("""^>\s?"""), "")
                .replace(Regex("""^[-*+]\s+"""), "· ")
                .replace(Regex("""!?\[([^\]]*)]\([^)]*\)"""), "$1")
                .replace(Regex("""(\*\*|__|~~|`)"""), "")
                .replace(Regex("""(?<![\w*])\*(?!\s)([^*\n]+?)\*(?!\w)"""), "$1")
        }.replace(Regex("\n{3,}"), "\n\n").trim()

    /**
     * 用户已经在别处（小岱气泡、系统通知）看过这件事：[ids] 和 [category] 下的消息标已读，
     * [category] 下的待办标已看。气泡和收纳是同一件事的两个出口，不能各算各的已读。
     */
    fun acknowledge(data: InboxData, ids: Collection<String>, category: String?, now: Long): InboxData {
        val read = ids.toSet() + data.messages.filter { it.category == category }.map { it.id }
        val seen = category?.let { c -> data.todos[c].orEmpty().map { it.id } }.orEmpty()
        return data.copy(
            readAt = read.filter { it !in data.readAt }.associateWith { now } + data.readAt,
            seenTodos = data.seenTodos + seen,
        )
    }
}

/** 「待办数据变了，请重画桌面小组件」这一枪的宿主槽位。 */
object InboxWidgetHook {
    /** null = 本端没有桌面小组件。 */
    var onTodosChanged: (() -> Unit)? = null
}

/**
 * 收纳的存储：按账号一份 SharedPreferences，整份 JSON 读写，内存里缓存当前那份。
 * 写入方在后台线程，界面读 [version] 订阅变化。
 */
internal class InboxRowEdits(private val rows: CollectionRows.Editor) {
    fun set(field: String, value: String, present: Boolean): Boolean = with(rows) {
        val path = listOf(field)
        val id = CollectionRows.stringValue(value)
        if (find(path, id).isNotEmpty() == present) return@with false
        if (present) append(path, JsonPrimitive(value)) else delete(path, id)
        true
    }

    private fun editFields(fields: List<String>, transform: (InboxData) -> InboxData) {
        val old = JsonObject(fields.mapNotNull { field -> rows.get(listOf(field))?.let { field to it } }.toMap())
        val previous = AppJson.decodeFromJsonElement<InboxData>(old)
        val before = AppJson.encodeToJsonElement(previous) as JsonObject
        val next = AppJson.encodeToJsonElement(transform(previous)) as JsonObject
        for (field in fields) {
            if (before[field] == next[field]) continue
            if (field == "todos") {
                val oldTodos = before.getValue(field) as JsonObject
                val newTodos = next.getValue(field) as JsonObject
                for ((category, value) in newTodos) {
                    if (oldTodos[category] != value) rows.put(listOf(field, category), value)
                }
            } else rows.put(listOf(field), next.getValue(field))
        }
    }

    fun mergeMessages(items: List<InboxItem>, now: Long, category: String? = null) {
        editFields(listOf("messages", "readAt", "bubbled", "cleared")) { before ->
            val filtered = if (category == null) before else {
                val keep = items.mapTo(HashSet()) { it.id }
                before.copy(messages = before.messages.filter { it.category != category || it.id in keep })
            }
            InboxRules.merge(filtered, items, now)
        }
    }

    fun replaceTodos(category: String, items: List<InboxItem>, now: Long) =
        editFields(listOf("todos", "finished", "ignored", "seenTodos", "importance")) {
            InboxRules.replaceTodos(it, category, items, now)
        }

    fun setSwipe(kind: InboxSwipeKind, left: Boolean, action: InboxSwipeAction) {
        val path = listOf("swipe")
        val previous = rows.get(path) as? JsonObject
        val settings = previous?.let { AppJson.decodeFromJsonElement<InboxSwipeSettings>(it) } ?: InboxSwipeSettings()
        val next = AppJson.encodeToJsonElement(settings.with(kind, left, action)) as JsonObject
        rows.put(path, JsonObject(previous.orEmpty() + next))
    }

    fun setSchoolFetchedAt(at: Long) = rows.put(listOf("schoolFetchedAt"), JsonPrimitive(at))

    fun readTimes(ids: Collection<String>): Map<String, Long> = buildMap {
        for (id in ids) {
            val at = (rows.get(listOf("readAt", id)) as? JsonPrimitive)?.longOrNull
            if (at != null) put(id, at)
        }
    }

    fun setReadTime(id: String, at: Long?) = rows.put(listOf("readAt", id), at?.let(::JsonPrimitive))

    fun migrateRead(now: Long) {
        val legacy = rows.mapRows(listOf("read")) { (it as? JsonPrimitive)?.content }
        if (legacy.isEmpty()) return
        val existing = readTimes(legacy)
        for (id in legacy) if (id !in existing) setReadTime(id, now)
        rows.put(listOf("read"), null)
    }

    fun markRead(ids: Collection<String>, now: Long) {
        migrateRead(now)
        val existing = readTimes(ids)
        for (id in ids) if (id !in existing) setReadTime(id, now)
    }

    fun acknowledge(ids: Collection<String>, category: String, now: Long) {
        val messages = rows.mapRows(listOf("messages")) { element ->
            val message = element as? JsonObject
            if ((message?.get("category") as? JsonPrimitive)?.content != category) null
            else (message?.get("id") as? JsonPrimitive)?.content
        }
        markRead(ids.toSet() + messages, now)
        val todos = rows.mapRows(listOf("todos", category)) { element ->
            ((element as? JsonObject)?.get("id") as? JsonPrimitive)?.content
        }
        for (id in todos) set("seenTodos", id, true)
    }

    fun clearMessages(ids: Collection<String>, now: Long): Map<String, Long> {
        migrateRead(now)
        val before = readTimes(ids)
        for (id in ids) {
            set("cleared", id, true)
            if (id !in before) setReadTime(id, now)
        }
        return before
    }

    fun unclearMessages(ids: Collection<String>, before: Map<String, Long>, now: Long) {
        migrateRead(now)
        for (id in ids) {
            set("cleared", id, false)
            setReadTime(id, before[id])
        }
    }

    fun setImportance(id: String, level: Int) =
        rows.put(listOf("importance", id), level.takeUnless { it == InboxRules.IMPORTANCE_NONE }?.let(::JsonPrimitive))

    fun ignore(id: String, now: Long) = with(rows) {
        val identity = CollectionRows.id(id)
        val item = objectKeys(listOf("todos")).firstNotNullOfOrNull { category ->
            find(listOf("todos", category), identity).firstOrNull()
        } ?: return@with
        set("ignored", id, true)
        delete(listOf("finished"), identity)
        append(listOf("finished"), JsonObject(mapOf("item" to item, "at" to JsonPrimitive(now), "ignored" to JsonPrimitive(true))))
    }

    fun unignore(id: String) {
        set("ignored", id, false)
        rows.update(listOf("finished"), CollectionRows.id(id)) {
            if (((it as? JsonObject)?.get("ignored") as? JsonPrimitive)?.booleanOrNull == true) null else it
        }
    }

    fun drop(id: String): Int = with(rows) {
        val importance = get(listOf("importance", id))?.let { AppJson.decodeFromJsonElement<Int>(it) }
            ?: InboxRules.IMPORTANCE_NONE
        val identity = CollectionRows.id(id)
        for (category in objectKeys(listOf("todos"))) delete(listOf("todos", category), identity)
        delete(listOf("finished"), identity)
        set("seenTodos", id, false)
        set("ignored", id, false)
        setImportance(id, InboxRules.IMPORTANCE_NONE)
        importance
    }
}

object InboxStore {
    private var cached: Pair<String, InboxData>? = null

    var version by singletonState { mutableIntStateOf(0) }
        private set

    /** 持久化：`keyValueStore("inbox<账号后缀>")`。 */
    fun accountStoreName(account: String?) = "inbox${com.xjtu.toolbox.platform.collectionSuffix(account)}"

    private fun prefs(account: String?) = keyValueStore(accountStoreName(account))

    // 平台锁：Android / JVM 上是 `synchronized`，Web 单线程直跑。
    private val lock = Any()

    fun load(account: String? = AccountContext.activeAccountId): InboxData =
        synchronizedBlock(lock) { loadLocked(account) }

    /** A system worker may have committed while the window was hidden. */
    fun reloadExternal(account: String) = synchronizedBlock(lock) {
        val store = prefs(account)
        if (store is ProcessSnapshotStore) {
            val previous = cached?.takeIf { it.first == com.xjtu.toolbox.platform.collectionSuffix(account) }?.second
            store.withFreshSnapshot {
                if (previous != decode(store.getString("data"))) {
                    if (cached?.first == com.xjtu.toolbox.platform.collectionSuffix(account)) cached = null
                    version++
                }
            }
        }
    }

    /** A launcher process can outlive the window that last edited the inbox. */
    fun readForWidget(account: String?): InboxData = synchronizedBlock(lock) {
        val store = prefs(account)
        store.withFreshSnapshot { decode(store.getString("data")) }
    }

    private fun decode(raw: String?) = raw
        ?.let { runCatching { AppJson.decodeFromString<InboxData>(it) }.getOrNull() }
        ?.let { InboxRules.migrate(it, Clock.System.now().toEpochMilliseconds()) }
        ?: InboxData()

    private fun loadLocked(account: String?): InboxData {
        val key = com.xjtu.toolbox.platform.collectionSuffix(account)
        cached?.let { (k, d) -> if (k == key) return d }
        val data = decode(prefs(account).getString("data"))
        cached = key to data
        return data
    }

    private fun <T> edit(
        account: String?,
        rows: (InboxRowEdits.() -> T)? = null,
        durable: Boolean = false,
        changed: (T) -> Boolean = { true },
        block: (InboxData) -> Pair<InboxData, T>,
    ): T {
        val result = synchronizedBlock(lock) {
            val store = prefs(account)
            val rowStore = if (rows == null) null else store.rowEditorFor("data")
            if (rowStore != null && rows != null) {
                rowStore.editRows("data") {
                    val editor = InboxRowEdits(this)
                    editor.migrateRead(Clock.System.now().toEpochMilliseconds())
                    editor.rows()
                }.also {
                    if (changed(it)) {
                        if (cached?.first == com.xjtu.toolbox.platform.collectionSuffix(account)) cached = null
                        version++
                    }
                }
            } else {
                val (next, value) = store.withFreshSnapshot {
                    // A worker may have merged messages since the UI decoded its copy.
                    if (store is ProcessSnapshotStore) cached = null
                    val change = block(loadLocked(account))
                    val data = AppJson.encodeToString(change.first)
                    if (durable) store.putStringDurably("data", data) else store.putString("data", data)
                    change
                }
                cached = com.xjtu.toolbox.platform.collectionSuffix(account) to next
                version++
                value
            }
        }
        if (changed(result) && com.xjtu.toolbox.platform.collectionSuffix(account) ==
            com.xjtu.toolbox.platform.collectionSuffix(AccountContext.activeAccountId)
        ) runCatching { InboxWidgetHook.onTodosChanged?.invoke() }
        return result
    }

    private fun updateRows(account: String?, rows: InboxRowEdits.() -> Unit, block: (InboxData) -> InboxData) =
        edit(account, rows) { block(it) to Unit }

    /** 删除账号缓存时同时丢掉磁盘和进程内的收纳记录。[account] 为 null 是不分账号的那一份（网页端）。 */
    fun clearAccount(account: String?) = synchronizedBlock(lock) {
        val store = prefs(account)
        store.withFreshSnapshot { store.putStringDurably("data", null) }
        if (cached?.first == com.xjtu.toolbox.platform.collectionSuffix(account)) cached = null
        version++
    }

    /** 当前账号的快照；在 Composable 里调用会随写入重组。 */
    fun snapshot(): InboxData {
        if (version < 0) return InboxData()
        return load()
    }

    fun post(items: List<InboxItem>, account: String? = AccountContext.activeAccountId) {
        if (items.isEmpty()) return
        val now = Clock.System.now().toEpochMilliseconds()
        updateRows(account, { mergeMessages(items, now) }) { InboxRules.merge(it, items, now) }
    }

    fun post(item: InboxItem, account: String? = AccountContext.activeAccountId) = post(listOf(item), account)

    /** 后台提醒等到收纳真正写入后才推进自己的待投递记录。 */
    fun postDurably(item: InboxItem, account: String?) = postDurably(listOf(item), account)

    fun postDurably(items: List<InboxItem>, account: String?) {
        if (items.isEmpty()) return
        val now = Clock.System.now().toEpochMilliseconds()
        edit(account, rows = { mergeMessages(items, now) }, durable = true) {
            InboxRules.merge(it, items, now) to Unit
        }
    }

    /** 整类替换：[items] 里没有的该类旧消息删掉，其余照常合并。给公告这种「当前有效的全集」用。 */
    fun replace(category: String, items: List<InboxItem>, account: String? = AccountContext.activeAccountId) {
        val now = Clock.System.now().toEpochMilliseconds()
        val keep = items.mapTo(HashSet()) { it.id }
        updateRows(account, { mergeMessages(items, now, category) }) { d ->
            val pruned = d.copy(messages = d.messages.filter { it.category != category || it.id in keep })
            InboxRules.merge(pruned, items, now)
        }
    }

    fun setTodos(category: String, items: List<InboxItem>, account: String? = AccountContext.activeAccountId) {
        val now = Clock.System.now().toEpochMilliseconds()
        updateRows(account, { replaceTodos(category, items, now) }) { InboxRules.replaceTodos(it, category, items, now) }
    }

    /** 后台任务只有在待办写入成功后才能推进提醒游标。 */
    fun setTodosDurably(category: String, items: List<InboxItem>, account: String?) {
        val now = Clock.System.now().toEpochMilliseconds()
        edit(account, rows = { replaceTodos(category, items, now) }, durable = true) {
            InboxRules.replaceTodos(it, category, items, now) to Unit
        }
    }

    fun markRead(ids: Collection<String>) = markRead(ids, AccountContext.activeAccountId)

    fun markRead(ids: Collection<String>, account: String?) {
        if (ids.isEmpty()) return
        val now = Clock.System.now().toEpochMilliseconds()
        updateRows(account, { markRead(ids, now) }) { d ->
            d.copy(readAt = ids.filter { it !in d.readAt }.associateWith { now } + d.readAt)
        }
    }

    fun markAllRead() = markRead(load().messages.map { it.id })

    /** 待办页看过的待办不再算进首页红点。 */
    fun markTodosSeen(ids: Collection<String>) {
        val account = AccountContext.activeAccountId
        if (ids.isEmpty()) return
        if (prefs(account).rowEditorFor("data") == null && ids.all { it in load(account).seenTodos }) return
        edit(account, rows = {
            var changed = false
            for (id in ids) if (set("seenTodos", id, true)) changed = true
            changed
        }, changed = { it }) { it.copy(seenTodos = it.seenTodos + ids) to true }
    }

    fun ignoreTodo(id: String) {
        val now = Clock.System.now().toEpochMilliseconds()
        updateRows(AccountContext.activeAccountId, { ignore(id, now) }) { InboxRules.ignore(it, id, now) }
    }

    fun unignoreTodo(id: String, account: String? = AccountContext.activeAccountId) =
        updateRows(account, { unignore(id) }) { InboxRules.unignore(it, id) }

    fun dropTodo(id: String, account: String? = AccountContext.activeAccountId) {
        dropTodoWithImportance(id, account)
    }

    internal fun dropTodoWithImportance(id: String, account: String?): Int =
        edit(account, { drop(id) }) { InboxRules.dropTodo(it, id) to InboxRules.importanceOf(it, id) }

    /** 滑掉一组消息。返回清除前这些消息的已读记录，撤销时交给 [unclearMessages]。 */
    fun clearMessages(ids: Collection<String>): Map<String, Long> {
        val now = Clock.System.now().toEpochMilliseconds()
        return edit(AccountContext.activeAccountId, { clearMessages(ids, now) }) {
            InboxRules.clear(it, ids, now) to it.readAt.filterKeys { id -> id in ids }
        }
    }

    fun unclearMessages(ids: Collection<String>, readBefore: Map<String, Long>) =
        updateRows(AccountContext.activeAccountId, { unclearMessages(ids, readBefore, Clock.System.now().toEpochMilliseconds()) }) {
            InboxRules.unclear(it, ids, readBefore)
        }

    fun setSwipe(kind: InboxSwipeKind, left: Boolean, action: InboxSwipeAction) =
        updateRows(AccountContext.activeAccountId, { setSwipe(kind, left, action) }) {
            it.copy(swipe = it.swipe.with(kind, left, action))
        }

    /** 给一条待办标重要程度；只影响角标与通知措辞，不影响排序。 */
    fun setImportance(id: String, level: Int, account: String? = AccountContext.activeAccountId) =
        updateRows(account, { setImportance(id, level) }) { InboxRules.setImportance(it, id, level) }

    fun markBubbled(id: String) = updateRows(AccountContext.activeAccountId, { set("bubbled", id, true) }) { it.copy(bubbled = it.bubbled + id) }

    /** 在收纳以外看过了（点了小岱气泡等）：对应消息标已读、待办标已看。见 [InboxRules.acknowledge]。 */
    fun acknowledge(
        ids: Collection<String> = emptyList(),
        category: String? = null,
        account: String? = AccountContext.activeAccountId,
    ) {
        if (ids.isEmpty() && category == null) return
        val now = Clock.System.now().toEpochMilliseconds()
        if (category == null) markRead(ids, account)
        else updateRows(account, { acknowledge(ids, category, now) }) {
            InboxRules.acknowledge(it, ids, category, now)
        }
    }

    fun setEnabled(category: String, enabled: Boolean) =
        updateRows(AccountContext.activeAccountId, { set("off", category, !enabled) }) { it.copy(off = if (enabled) it.off - category else it.off + category) }

    fun setPinned(category: String, pinned: Boolean) =
        updateRows(AccountContext.activeAccountId, { set("pinned", category, pinned) }) { it.copy(pinned = if (pinned) it.pinned + category else it.pinned - category) }

    fun setSchoolFetchedAt(at: Long, account: String?) =
        updateRows(account, { setSchoolFetchedAt(at) }) { it.copy(schoolFetchedAt = at) }

    /** 学校消息里出现过的来源，给开关列表自动加行。 */
    fun schoolCategories(data: InboxData): List<String> =
        data.messages.map { it.category }.filter(InboxCategories::isSchool).distinct().sorted()
}

