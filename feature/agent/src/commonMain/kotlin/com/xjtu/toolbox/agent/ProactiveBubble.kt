package com.xjtu.toolbox.agent

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.util.singletonState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.formatFixed
import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.ui.glass.CouiGlassPanel
import com.xjtu.toolbox.ui.glass.CouiPageBackdrop
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxRules
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.notification.noticeShortTitle

/**
 * 主动提醒的三档：关 / 少 / 标准。
 *
 * 只决定「要不要生成气泡」「要不要闲聊」「全局冷却多长」，不碰磁盘也不碰时间，
 * 所以这几条判断都拆成了下面几个纯函数，能直接对着枚举值单测。
 */
enum class ProactiveLevel { OFF, LOW, STANDARD }

/** 这一轮评估时各端手上有的事。拿不到的留空，对应的那条提醒就不触发。 */
class ProactiveSignals(
    val balance: Double? = null,
    val nextCourseName: String? = null,
    val minutesToClass: Long? = null,
    val newGradeCount: Int = 0,
    /** 原标题，气泡里显示时再变短。 */
    val latestNotice: String? = null,
    val latestNoticeLink: String? = null,
    val latestNoticeSource: NotificationSource? = null,
    val libraryPendingAction: String? = null,
    val examCountdown: com.xjtu.toolbox.schedule.ExamCountdown.Next? = null,
    /** 课表变更的一句摘要（`ScheduleDiff.pending`）。 */
    val scheduleChange: String? = null,
    val attendanceAlert: String? = null,
    val couponAlert: String? = null,
)

/** 小岱从哪知道该说什么，各端给一份。 */
interface ProactiveSource {
    /** 读本机缓存，不联网。 */
    suspend fun signals(): ProactiveSignals

    /** 闲话用得上的真事。戳它一下就要立刻出话，在主线程调。 */
    fun facts(): ChatterFacts

    /** [id] 这件事说过了，消费掉，不然冷却一过会重推同一条。 */
    fun consumed(id: String) = Unit

    /** 说不说介绍手机 App 功能的闲话（设闹钟、桌面小组件这些，只有手机上有）。 */
    val tellsAppFeatures: Boolean get() = false
}

object ProactiveRules {

    private const val GLOBAL_COOLDOWN_MS = 15 * 60 * 1000L
    private const val RULE_COOLDOWN_MS = 60 * 60 * 1000L

    /** 「少」档下正事提醒之间的全局冷却：从 15 分钟拉到 1 小时，只留真正要紧的事。 */
    private const val LOW_GLOBAL_COOLDOWN_MS = 60 * 60 * 1000L

    /**
     * 同一时段里两句闲话的间隔。节奏主要靠「每个时段第一次打开必说一句」（见 [chatterSlot]）：
     * 打开校园 App 多半只停一两分钟，按「距上次说话 25 分钟」算，大部分打开一句都碰不上。
     * 同一时段里再开，隔 10 分钟才说下一句，不至于不停地冒。
     */
    private const val CHATTER_COOLDOWN_MS = 10 * 60 * 1000L

    /** 闲话被划掉后的冷却翻倍，最多翻到这么长：划掉几次就一整天不说话，太冷了。 */
    private const val CHATTER_MAX_COOLDOWN_MS = 60 * 60 * 1000L

    /** 新时段的第一句闲话不受全局冷却约束，但离上一个气泡至少隔这么久，别连着冒。 */
    private const val SLOT_GAP_MS = 3 * 60 * 1000L

    const val CHATTER_ID = "chatter"

    const val FIRST_DELAY_MS = 3_000L
    const val EVAL_INTERVAL_MS = 60_000L
    const val AUTO_DISMISS_MS = 8_000L

    /**
     * 考试提前几天开始提醒，直接引用日程页考试卡片变红的同一个阈值——气泡说「快考试了」
     * 的那一刻，必须和卡片变红的那一刻是同一天，不然用户会觉得两处对不上。
     */
    private val EXAM_AHEAD_DAYS = com.xjtu.toolbox.schedule.ExamCountdown.SOON_DAYS

    private const val LOW_BALANCE = 50.0
    private const val CLASS_AHEAD_MIN = 30L

    private const val PREFS = PIDAI_PROACTIVE_STORE
    private const val LEVEL_KEY = PIDAI_LEVEL_KEY

    private val prefs get() = keyValueStore(PREFS)

    private fun nowMs() = Clock.System.now().toEpochMilliseconds()

    /** 当前挡位，给设置面板做即时回显；`pick()` 自己每次都直接从磁盘读，不依赖这份缓存。 */
    val proactiveLevel: ProactiveLevel get() = shownLevel
    private var shownLevel by singletonState { mutableStateOf(ProactiveLevel.STANDARD) }

    /** 从磁盘读一次并写入上面那份缓存。设置面板打开时调一次即可。 */
    fun loadProactiveLevel() {
        shownLevel = readProactiveLevel()
    }

    /** 选择之后立即落盘 + 更新缓存。安卓的后台简报也跟着这一档，由调用方重排。 */
    fun setProactiveLevel(level: ProactiveLevel) {
        shownLevel = level
        prefs.putString(LEVEL_KEY, level.name)
    }

    /** 直接读盘（后台任务用，不依赖界面里的缓存）。 */
    fun currentLevel(): ProactiveLevel = readProactiveLevel()

    private fun readProactiveLevel(): ProactiveLevel =
        prefs.getString(LEVEL_KEY)
            ?.let { raw -> ProactiveLevel.entries.firstOrNull { it.name == raw } }
            ?: ProactiveLevel.STANDARD

    /** 关档完全不生成；少、标准两档都保留「正事」提醒。 */
    fun alertsAllowed(level: ProactiveLevel): Boolean = level != ProactiveLevel.OFF

    /** 只有标准档才闲聊；少档只保留下节课、考试、余额这类正事。 */
    fun chatterAllowed(level: ProactiveLevel): Boolean = level == ProactiveLevel.STANDARD

    /** 少档把正事提醒之间的全局冷却从 15 分钟拉到 1 小时；标准档维持原样。 */
    fun globalCooldownMs(level: ProactiveLevel): Long =
        if (level == ProactiveLevel.LOW) LOW_GLOBAL_COOLDOWN_MS else GLOBAL_COOLDOWN_MS

    fun lastShownAt(id: String): Long = stamp("shown_$id")
    fun lastAnyAt(): Long = stamp("shown_any")
    /** 上一个正事提醒（不含闲话）的时刻：正事之间的全局冷却只看它，闲话不把正事往后推。 */
    private fun lastAlertAt(): Long = stamp("shown_alert_at")
    private fun lastChatterAt(): Long = stamp("shown_chatter_at")

    /**
     * 读一个「上次冒泡」的时间戳。比现在还晚的（手机时钟拨到未来时记下的）当作没冒过：
     * 不然「现在 − 上次」一直是负数，永远小于冷却，气泡会一直不冒，直到真的走到那个时间。
     */
    private fun stamp(key: String): Long {
        val t = prefs.getLong(key, 0L)
        return if (t > nowMs() + 60_000L) 0L else t
    }

    /**
     * 闲话的时段：深夜 0–5、早上 6–10、中午 11–13、下午 14–17、晚上 18–23。
     * 每个时段第一次打开 App 必说一句，和闲话池里按时段写的句子对得上。
     */
    internal fun chatterSlot(hour: Int): Int = when (hour) {
        in 0..5 -> 0
        in 6..10 -> 1
        in 11..13 -> 2
        in 14..17 -> 3
        else -> 4
    }

    private fun slotKey(nowMs: Long): String {
        val t = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(CampusTimeZone)
        return "${t.date}#${chatterSlot(t.hour)}"
    }

    private fun isNewSlot(nowMs: Long): Boolean =
        prefs.getString("chatter_slot") != slotKey(nowMs)

    /**
     * 记下"自动冒过一次"。
     *
     * 关键改动：闲话现在**也**写 `shown_any`。原来只写 `shown_chatter_at`，
     * 于是闲话完全绕开了 15 分钟的全局冷却——正事气泡刚收，闲话立刻能接上，
     * 用户看到的就是它自顾自连着蹦。现在两条线共用同一个全局节流，
     * 「上次说话到现在」不够 15 分钟就一句都不说。
     */
    fun markShown(id: String) {
        val now = nowMs()
        prefs.putLong("shown_$id", now)
        prefs.putLong("shown_any", now)
        if (id == CHATTER_ID) {
            prefs.putLong("shown_chatter_at", now)
            prefs.putString("chatter_slot", slotKey(now))
        } else {
            prefs.putLong("shown_alert_at", now)
        }
    }

    fun markShown(message: ProactiveMessage) {
        markShown(message.id)
        message.chatterLineId?.let { rememberChatterLine(it) }
        message.birthdayOf?.let { ChatterFactsLoader.recordBirthdayWished(it) }
        message.chatterOnce?.let { ChatterFactsLoader.recordOnce(it) }
    }

    /**
     * 记下"用户戳了一下，它回了一句"。
     *
     * 和 [markShown] 的区别是**不写 `shown_any`**：主动逗它不该把正事气泡憋回去
     * 15 分钟。只推进闲话自己的时间戳，并记住这句话别马上重复。
     */
    fun markTapped(message: ProactiveMessage) {
        val now = nowMs()
        prefs.putLong("shown_${message.id}", now)
        prefs.putLong("shown_chatter_at", now)
        message.chatterLineId?.let { rememberChatterLine(it) }
        message.birthdayOf?.let { ChatterFactsLoader.recordBirthdayWished(it) }
        message.chatterOnce?.let { ChatterFactsLoader.recordOnce(it) }
    }

    private fun chatterRecent(): List<String> =
        prefs.getString("chatter_recent")
            .orEmpty()
            .split(',')
            .filter { it.isNotBlank() }

    fun rememberChatterLine(lineId: String) {
        val next = (listOf(lineId) + chatterRecent()).distinct().take(12)
        prefs.putString("chatter_recent", next.joinToString(","))
    }

    fun markDismissed(id: String) {
        val n = prefs.getInt("dismiss_$id", 0) + 1
        prefs.putInt("dismiss_$id", n)
    }

    private fun cooldownFor(id: String): Long {
        val dismissed = prefs.getInt("dismiss_$id", 0)
        val factor = (1 shl dismissed.coerceAtMost(3)).toLong()
        if (id == CHATTER_ID) return (CHATTER_COOLDOWN_MS * factor).coerceAtMost(CHATTER_MAX_COOLDOWN_MS)
        val base = when (id) {
            CHATTER_ID -> CHATTER_COOLDOWN_MS
            // 考试倒计时的窗口有三天，用一小时的通用冷却会在这三天里反复念叨同一件事。
            // 半天一次已经足够：这是"别忘了"，不是"马上去做"。
            "exam" -> 12 * 60 * 60 * 1000L
            else -> RULE_COOLDOWN_MS
        }
        return base * factor
    }

    fun markUseful(id: String) {
        prefs.putInt("dismiss_$id", 0)
    }

    /** 此刻该不该冒一句、冒哪句。只看冷却，不管气泡位空不空。 */
    suspend fun pick(source: ProactiveSource): ProactiveMessage? = pick(source.signals(), source)

    internal fun pick(signals: ProactiveSignals, source: ProactiveSource): ProactiveMessage? {
        val level = readProactiveLevel()
        if (!alertsAllowed(level)) return null
        val now = nowMs()
        val cooldown = globalCooldownMs(level)
        val alert = pickAlert(now, signals, cooldown)
        if (alert != null) return alert
        if (!chatterAllowed(level)) return null
        // 新时段的第一次打开必说一句：不等全局冷却，只要别紧跟着上一个气泡
        if (isNewSlot(now)) {
            if (now - lastAnyAt() < SLOT_GAP_MS) return null
            return pickChatter(now, signals, source, ignoreCooldown = true)
        }
        if (now - lastAnyAt() < cooldown) return null
        return pickChatter(now, signals, source)
    }

    private fun pickAlert(now: Long, signals: ProactiveSignals, globalCooldownMs: Long): ProactiveMessage? = with(signals) {
        // 正事之间按全局冷却；刚冒过一句闲话只让开几分钟，别连着冒，也不把等着的待办往后推一整轮
        if (now - lastAlertAt() < globalCooldownMs) return null
        if (now - lastAnyAt() < SLOT_GAP_MS) return null
        var inboxPick: com.xjtu.toolbox.inbox.InboxGroup? = null
        val candidates = buildList {
            // 课表变更排最前：调课停课换教室不知道就会白跑一趟，
            // 而学校改课表是不通知的，App 是唯一可能告诉他的地方。
            if (scheduleChange != null) {
                add(ProactiveMessage("schedule_change", scheduleChange, openRoute = AppRoute.Schedule, inboxCategory = InboxCategories.SCHEDULE))
            }
            // 只在异常**新增**时才有值（见 HomeStatsRefresher），所以到这里就直接报。
            // 措辞保持中性——按用户要求，成绩、体测、考勤这类事一律不调侃。
            if (attendanceAlert != null) {
                add(ProactiveMessage("attendance", attendanceAlert, openRoute = AppRoute.Attendance, inboxCategory = InboxCategories.ATTENDANCE))
            }
            // 考试：新版分级布局没有独立考试页，点日程也落不到那层 sheet。
            // 进屁岱，并把这场考试的缓存字段当快照——对准「点的是哪场」，缺的仍调工具。
            if (examCountdown != null && examCountdown.daysLeft <= EXAM_AHEAD_DAYS) {
                val exam = examCountdown.exam
                add(
                    ProactiveMessage(
                        id = "exam",
                        text = "${exam.courseName}${examCountdown.label}",
                        prompt = "${exam.courseName}什么时候考、在哪考？帮我排一下复习",
                        eventSnapshot = eventFields(
                            "kind" to "exam",
                            "course" to exam.courseName,
                            "code" to exam.courseCode,
                            "date" to exam.examDate,
                            "time" to exam.examTime,
                            "location" to exam.location,
                            "seat" to exam.seatNumber,
                            "daysLeft" to examCountdown.daysLeft.toString(),
                        ),
                    )
                )
            }
            // 图书馆：这两个动作有时限，不做就丢座位。点气泡去图书馆页，别再问一遍状态。
            if (libraryPendingAction != null) {
                add(
                    ProactiveMessage(
                        id = "library",
                        text = "图书馆座位该${libraryPendingAction}了",
                        openRoute = AppRoute.Library,
                        inboxCategory = InboxCategories.LIBRARY,
                    )
                )
            }
            // 加餐券排在余额前面：券不领不用就作废，而余额低了随时能充。
            if (couponAlert != null) {
                add(ProactiveMessage("coupon", couponAlert, openRoute = AppRoute.Coupon, inboxCategory = InboxCategories.COUPON))
            }
            // 电用完宿舍就断电，排在校园卡余额前面。
            if (balance != null && balance < LOW_BALANCE) {
                add(
                    ProactiveMessage(
                        id = "balance",
                        text = "校园卡只剩 ¥${formatFixed(balance, 2)} 了，记得充",
                        prompt = "我的校园卡余额还有多少？最近都花在哪了？",
                        eventSnapshot = eventFields(
                            "kind" to "campus_card",
                            "balance" to formatFixed(balance, 2),
                            "note" to "余额来自本地缓存，流水和是否最新需查工具",
                        ),
                    )
                )
            }
            if (newGradeCount > 0) {
                add(
                    ProactiveMessage(
                        id = "grade",
                        text = "有 $newGradeCount 门新成绩出了",
                        prompt = "帮我看看新出的成绩",
                        inboxCategory = InboxCategories.GRADE,
                        eventSnapshot = eventFields(
                            "kind" to "grades",
                            "newCount" to newGradeCount.toString(),
                            "note" to "快照只有门数，没有科目和分数",
                        ),
                    )
                )
            }
            if (nextCourseName != null && minutesToClass != null && minutesToClass in 0..CLASS_AHEAD_MIN) {
                add(
                    ProactiveMessage(
                        id = "class",
                        text = "${minutesToClass}分钟后上$nextCourseName",
                        openRoute = AppRoute.Schedule,
                    )
                )
            }
            if (!latestNotice.isNullOrBlank()) {
                // 「OA 通知」这个来源名自己带「通知」，不重复写
                val sender = latestNoticeSource?.displayName?.removeSuffix("通知")?.trim() ?: "学校"
                add(
                    ProactiveMessage(
                        id = "notice",
                        text = "${sender}新通知：${noticeShortTitle(latestNotice, source = latestNoticeSource)}",
                        openRoute = if (!latestNoticeLink.isNullOrBlank()) {
                            AppRoute.Browser(latestNoticeLink)
                        } else {
                            AppRoute.Notification
                        },
                        // 点开的就是这一条通知：收纳里同一条（id 见 OwnInbox.notice）一起标已读，不动别的
                        inboxIds = listOfNotNull(latestNoticeLink?.takeIf { it.isNotBlank() }?.let { "notice:$it" }),
                    )
                )
            }
            // 学校推来的新消息：一天内、没读过的只念一次（走 "inbox" 的规则冷却，一小时最多一条），点开进收纳
            val inbox = InboxStore.load()
            inboxPick = InboxRules.groups(inbox, now).firstOrNull {
                it.unread && InboxCategories.isSchool(it.latest.category) &&
                    it.latest.id !in inbox.bubbled && now - it.latest.time < 24 * 60 * 60 * 1000L
            }
            inboxPick?.let { g ->
                add(
                    ProactiveMessage(
                        INBOX_ID, "${g.latest.source}：${g.latest.title}",
                        openRoute = AppRoute.Inbox,
                        // 气泡念的是这一组（同来源同标题折叠成一条），点开就是看过这一组
                        inboxIds = g.ids,
                    )
                )
            }
        }
        candidates.firstOrNull { m ->
            now - lastShownAt(m.id) >= cooldownFor(m.id)
        }?.also { m ->
            if (m.id == INBOX_ID) inboxPick?.let { InboxStore.markBubbled(it.latest.id) }
        }?.let { it.copy(text = it.text.take(ProactiveMessage.MAX_CHARS)) }
    }

    private const val INBOX_ID = "inbox"

    /**
     * 用户**主动点**屁岱时的闲话，和自动冒泡走两套规则。
     *
     * 这里刻意绕开闲话冷却：冷却是给"它自己突然开口"用的，防打扰；
     * 而用户戳它一下却不吭声，看起来就是坏了。但仍然避开最近说过的句子，
     * 免得连点两下讲同一句。
     *
     * 「几分钟后上课」拿不到（那份状态在首页），但今天有哪些课、节假日从本地缓存读（[ChatterFactsLoader]），
     * 情景句照样能出。
     *
     * 「关」档连点击也不回话：用户把它关了，就是不想看见任何气泡，
     * 戳一下只是想切到屁岱 tab。
     */
    fun pickOnTap(source: ProactiveSource): ProactiveMessage? {
        if (readProactiveLevel() == ProactiveLevel.OFF) return null
        // 头一回戳它，先透露连戳有彩蛋，之后不再说
        if (!prefs.getBoolean(COMBO_HINT_KEY, false)) {
            prefs.putBoolean(COMBO_HINT_KEY, true)
            return ProactiveMessage(id = CHATTER_ID, text = "悄悄告诉你：连戳我三下有彩蛋", prompt = "", fullReveal = true)
        }
        return chatter(source, null, null)
    }

    private fun pickChatter(now: Long, signals: ProactiveSignals, source: ProactiveSource, ignoreCooldown: Boolean = false): ProactiveMessage? {
        if (!ignoreCooldown && now - lastChatterAt() < cooldownFor(CHATTER_ID)) return null
        return chatter(source, signals.nextCourseName, signals.minutesToClass)
    }

    private fun chatter(source: ProactiveSource, nextCourseName: String?, minutesToClass: Long?): ProactiveMessage? {
        val facts = source.facts()
        val line = ChatterPool.pick(
            nowOnCampus(), chatterRecent(), nextCourseName, minutesToClass, facts, promos = source.tellsAppFeatures, extra = ChatterPool.themed(),
        ) ?: return null
        return ProactiveMessage(
            id = CHATTER_ID,
            text = line.text,
            prompt = "",
            fullReveal = true,
            chatterLineId = line.id,
            birthdayOf = line.birthdayOf,
            chatterOnce = line.once,
        )
    }

    /** 气泡事件快照：只写非空字段，给模型当「点的是哪件事」。 */
    private fun eventFields(vararg fields: Pair<String, String?>): String =
        fields.mapNotNull { (k, v) -> v?.takeIf { it.isNotBlank() }?.let { "$k: $it" } }
            .joinToString("\n")
}

/**
 * 屁岱主动气泡。
 *
 * 材质换成 COUI 浮层（[CouiGlassPanel]）：原来那套 kyant `drawBackdrop` + 自定义尖角形状
 * 一起删掉了——COUI 的浮层只认圆角矩形（SDF），尖角画不了，所以气泡现在是一块圆角卡片，
 * 从自己底边中点弹出来。
 */
@Composable
fun ProactiveBubbleView(
    message: ProactiveMessage,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    onTimeout: () -> Unit,
    maxWidth: androidx.compose.ui.unit.Dp = 280.dp,
    /**
     * 玻璃采样源：页面内容那层（`LocalCouiGlassBarBackdrop` 转出来的）。
     * null（经典风格 / 非 Android）时退回主色实底——气泡承白字，兜底不能是纯白/黑。
     */
    pageBackdrop: CouiPageBackdrop? = null,
    modifier: Modifier = Modifier,
    /** 从哪一点弹出来、收回哪一点；默认自己底边中点，底栏上传小岱球所在的那一点。 */
    pivot: TransformOrigin = TransformOrigin(0.5f, 1f),
) {
    // visible 只管"气泡在不在"，**不跟着文案走**。
    //
    // 之前它 remember(id, text)：换一条闲话时先被重置成 false 再由下面的 effect 置回 true，
    // 但这两次赋值发生在同一帧内，AnimatedVisibility 根本觉察不到变化，
    // 于是连点屁岱时气泡只是原地换字，一点动静没有——它是"活的"这件事就没了。
    //
    // 现在拆成两层：外层 AnimatedVisibility 负责整体出现/消失，
    // 内层 AnimatedContent 负责一条换一条，每次换都从尖角重新弹一遍。
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(message.id, message.text) {
        visible = true
        delay(ProactiveRules.AUTO_DISMISS_MS)
        visible = false
        delay(200)
        onTimeout()
    }
    AnimatedVisibility(
        visible = visible,
        // 从尖角那一点**弹出来**，而不是淡入。初始缩放压到 0.35 再用欠阻尼 spring 回弹，
        // 观感上就是"从屁岱头顶长出来"；tween 做不出这个过冲，只会像一张图渐显。
        // 淡入要比缩放快得多收尾，否则半透明的放大过程会显得糊。
        enter = fadeIn(animationSpec = tween(90)) +
            scaleIn(
                initialScale = 0.35f,
                transformOrigin = pivot,
                animationSpec = tween(320, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            ),
        // 收回去也回到同一点，别原地淡出。
        exit = fadeOut(animationSpec = tween(140)) +
            scaleOut(
                targetScale = 0.6f,
                transformOrigin = pivot,
                animationSpec = tween(160),
            ),
        modifier = modifier.wrapContentWidth(),
    ) {
        AnimatedContent(
            targetState = message,
            transitionSpec = {
                // 新的一条从底边弹出来，旧的一条同时缩回底边。两者叠在一起，
                // 看着就是"它又说了一句"，而不是"文字被替换了"。
                (
                    fadeIn(animationSpec = tween(90)) +
                        scaleIn(
                            initialScale = 0.5f,
                            transformOrigin = pivot,
                            animationSpec = tween(280, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                        )
                    ).togetherWith(
                    fadeOut(animationSpec = tween(90)) +
                        scaleOut(
                            targetScale = 0.7f,
                            transformOrigin = pivot,
                            animationSpec = tween(110),
                        )
                // 尺寸变化不裁剪：长短不一的两条在交叉淡入淡出时不该被对方的框切掉。
                ) using SizeTransform(clip = false)
            },
            contentAlignment = Alignment.BottomCenter,
            label = "proactiveBubbleSwap",
        ) { shown ->
        val bubbleShape = RoundedCornerShape(18.dp)
        val isDark = LocalIsDarkTheme.current
        val accent = MiuixTheme.colorScheme.primary
        // 玻璃之上还要叠一层够浓的主色，不然文字在模糊+高光背景上会花。深色模式下
        // 背景本身更暗，主色不用叠那么浓也能撑住对比度；浅色模式下背景更亮，要叠浓一点。
        val glassSurfaceTint = accent.copy(alpha = if (isDark) 0.72f else 0.85f)
        CouiGlassPanel(
            pageBackdrop = pageBackdrop,
            modifier = Modifier
                .wrapContentWidth()
                .widthIn(max = maxWidth)
                // 气泡是冒出来浮在页面上的，给它一圈和自己同色的柔影：像主色的光晕，
                // 不是灰黑的投影。
                .dropShadow(bubbleShape) {
                    radius = 14.dp.toPx()
                    color = accent
                    alpha = if (isDark) 0.45f else 0.30f
                    offset = androidx.compose.ui.geometry.Offset(0f, 4.dp.toPx())
                }
                .clickable(onClick = onOpen),
            cornerRadius = 18.dp,
            tint = glassSurfaceTint,
            // 兜底不能是纯白/纯黑：气泡上承的是白字。
            fallbackColor = accent,
        ) {
        Row(
            Modifier
                .wrapContentWidth()
                .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                shown.text,
                modifier = Modifier.wrapContentWidth(),
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onPrimary,
                maxLines = if (shown.fullReveal) 2 else 1,
                overflow = if (shown.fullReveal) TextOverflow.Clip else TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "关闭提醒",
                    tint = MiuixTheme.colorScheme.onPrimary.copy(alpha = 0.7f),
                    modifier = Modifier.size(13.dp),
                )
            }
        }
        }
        }
    }
}
