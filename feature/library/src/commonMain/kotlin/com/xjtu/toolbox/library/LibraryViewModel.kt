package com.xjtu.toolbox.library

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.library.l10n.LibraryStrings
import com.xjtu.toolbox.library.l10n.LibraryStringsTable
import com.xjtu.toolbox.platform.keyValueStore
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock

// ══════ 本地偏好 ══════

/** 图书馆本地偏好所在的存储（Android 上就是那个 SharedPreferences 文件，名字不能改）。 */
private const val PREF_NAME = LibraryHomeCampus.PREF_NAME
private const val KEY_CAMPUS = "library_campus"

/** 切去别的校区时记下原校区：进程被杀走不到 onCleared，下次进页面补切回去。 */
private const val KEY_VIEW_MODE = "seat_view_mode"
/** 用户上次手动选的校区 / 楼层 / 区域（键名后缀账号）。 */
private const val KEY_LAST_CAMPUS = "seat_last_campus"
private const val KEY_LAST_FLOOR = "seat_last_floor"
private const val KEY_LAST_AREA = "seat_last_area"
internal const val VIEW_LIST = "列表" // l10n-ignore
internal const val VIEW_PLAN = "平面图" // l10n-ignore

/** 每开一次座位页加一，旧页的切回只在没有新页接手时生效；只在主线程递增，切回回调在后台线程只读。 */
@Volatile private var screenGeneration = 0

internal sealed interface LibraryEvent {
    data object AuthExpired : LibraryEvent
}

/**
 * 图书馆座位：校区 → 楼层 → 区域 → 座位（列表 / 平面图），预约、换座、预约操作。
 *
 * 看别的校区要改账号资料里的 rplace；离开页面（[onCleared]）时切回进页面时的校区，
 * 在别的校区约成了座位就改认那个校区。
 *
 *  - 取数从 `LibraryApi(site)` 换成端口 [LibrarySource]（读那几路 + 写那三路 + 收藏，见那个接口的 KDoc）——
 *    屏不再认识 `SiteSession`，也不再自己挑 `Dispatchers.IO`（实现方包）；
 *  - `android.util.Log` 那几行本地排障日志删掉（`:core` 没有 `Log`，它不参与任何可观测行为）；
 *  - 会话失效由 `:core` 的标记接口 [SessionExpiredFailure] 认领（`:shared:data` 的 `AuthExpiredException`
 *    实现了它）——`catch` 抓不了接口，所以先抓 `Exception` 再判，与场馆/评教/成绩同一条缝；
 *  - 离开页面时「把校区切回去」那一枪由 [LibrarySource.restoreCampus] 自己发（它要一个不随页面取消的作用域）。
 *
 * 两处 `Dispatchers.IO` 换成 `Dispatchers.Default`（[Dispatchers.IO] 三端接口里没有）：一处是
 * 解码平面图（纯 CPU，只要不在主线程即可），一处是并行拉座位；真正的阻塞 IO 全在实现方那侧
 * （`AppLibrarySource` 自己包 IO），语义没变。
 *
 * [viewMode] 的初值与「平面图」这一档都跟着 [LibrarySource.hasSeatPlan]：没有布局/底图端点的端
 * （Web）落到列表，也不会去请求那些拿不到的数据。
 */
internal class LibraryViewModel(
    private val source: LibrarySource,
    private val demo: Boolean = false,
    initialTimer: LibraryBookingTimer? = null,
    private val onActed: ((LibraryBookingTimer?) -> Unit)? = null,
) : ViewModel() {
    private val prefs = keyValueStore(if (demo) "${PREF_NAME}_demo" else PREF_NAME)
    private val account = if (demo) AccountContext.suffixFor(com.xjtu.toolbox.account.DEMO_ACCOUNT_ID) else AccountContext.safeSuffix()
    /** 和小岱共用的「原校区」记录（见 [LibraryHomeCampus]）；init 里的 bootstrap 就要用，必须声明在它前面。 */
    private val home = LibraryHomeCampus(prefs, account)
    private val generation = ++screenGeneration
    private val eventChannel = Channel<LibraryEvent>(Channel.BUFFERED)
    val events = eventChannel.receiveAsFlow()

    var seats by mutableStateOf<List<SeatInfo>>(emptyList()); private set
    var areaStatsMap by mutableStateOf<Map<String, AreaStats>>(emptyMap()); private set
    // 初值 true：进页面先要问一次账号所在校区，免得先闪一下「暂无座位」
    var isLoading by mutableStateOf(true); private set
    var errorText by mutableStateOf<UiText?>(null)
    var errorMessage: String?
        get() = errorText?.resolve()
        set(value) { errorText = value?.let(UiText::raw) }
    private var seatGeneration = 0
    private var lastLoadedAreaCode: String? = null

    var bookingResult by mutableStateOf<BookResult?>(null)
    var isBooking by mutableStateOf(false); private set
    /**
     * 点了「预约」、等用户在确认框里核对的那个座位；确认后才发请求。
     * 一弹出就静默重拉一次这个区域（页面上的状态可能是几分钟前的），拉回来之前「确认」显示「正在核对」。
     */
    var seatConfirm: SeatConfirm?
        get() = seatConfirmState
        set(value) {
            seatConfirmState = value
            if (value != null && value.areaCode == selectedAreaCode && value.areaCode.isNotEmpty()) recheckBeforeConfirm()
        }
    private var seatConfirmState by mutableStateOf<SeatConfirm?>(null)

    /** 确认框弹出后的那次核对还在进行。 */
    private var confirmRechecking by mutableStateOf(false)
    /** 那次核对没拉到新状态（静默刷新失败、页面上还是旧数据）：不拿旧数据说「可以约」。 */
    private var confirmUnverified by mutableStateOf(false)
    private var recheckJob: Job? = null
    /** 核对的代次：关掉又马上重开时，旧那次收尾不能清掉新那次的标记。 */
    private var recheckGeneration = 0

    /**
     * 座位状态成功落地的次数（平面图、列表各自成功一次加一）。
     * 核对靠它分辨「真拉到了」和「只是加载结束了」；刷新钮靠它在数据一模一样时也知道刷新回来了。
     */
    var statusVersion by mutableStateOf(0)
        private set

    /** 平面图、列表各自成功落地的次数：约前核对只认当前视图那一路（并发时另一路落地不算核对成功）。 */
    private var planLanded = 0
    private var listLanded = 0
    private fun landedFor(plan: Boolean) = if (plan) planLanded else listLanded

    private fun recheckBeforeConfirm() {
        recheckJob?.cancel()
        val gen = ++recheckGeneration
        val plan = viewMode == VIEW_PLAN && source.hasSeatPlan
        val before = landedFor(plan)
        confirmRechecking = true
        confirmUnverified = false
        recheckJob = viewModelScope.launch {
            try {
                refreshAfterSeatAction()
                // 核对期间换了视图也不算：确认框按当前视图的数据判断
                val planNow = viewMode == VIEW_PLAN && source.hasSeatPlan
                if (gen == recheckGeneration) confirmUnverified = planNow != plan || landedFor(plan) == before
            } finally {
                if (gen == recheckGeneration) confirmRechecking = false
            }
        }
    }
    /** 扫桌面二维码进来要约的座位；校区一定下来就弹确认。 */
    var scanSeat by mutableStateOf<ScanSeatPrompt?>(null)

    /**
     * 手上这张预约是**在座位前扫码**约下来的：人此刻就坐在那儿，只是还没走入馆签到。
     *
     * 自动勿扰要用：学校显示的仍是「已预约」，而远程预约也是「已预约」，只有这个标记能区分。
     * 进程内记着就够——关掉 App 后再开，人是不是还在座位上本来就不知道了，
     * 那时以学校返回的「使用中」为准。
     */
    var bookedAtDesk by mutableStateOf(false); private set

    var myBooking by mutableStateOf<MyBookingInfo?>(null); private set
    /** 本地维护的待签到 / 暂离倒计时锚点（外部操作时 deadlineEpochMs 为 null）。 */
    var bookingTimer by mutableStateOf<LibraryBookingTimer?>(initialTimer); private set
    /** 成功查到过「我的预约」；在此之前 [myBooking] 为 null 只代表还不知道，不能当成没有预约往外发。 */
    var myBookingKnown by mutableStateOf(false); private set

    /** 最近一次查「我的预约」失败。 */
    var myBookingFailed by mutableStateOf(false); private set

    /** [myBooking] 那次查询是什么时候发出的（毫秒）。页面重新显示会再往外发一遍，宿主靠它认出这是旧的。 */
    var myBookingAt by mutableStateOf(0L); private set

    /** 用户操作成功过几次。操作之前发出的查询，回来时已经不作数。 */
    private var actions = 0

    /** 用户的操作成功了。倒计时没变也要告诉宿主，好让它丢掉更早发出的查询；单纯刷新不走这里。 */
    private fun acted(next: LibraryBookingTimer?) {
        actions++
        bookingTimer = next
        onActed?.invoke(next)
    }

    /** 查询失败时保留上一次的结果。 */
    private suspend fun loadMyBooking() {
        val before = actions
        val askedAt = Clock.System.now().toEpochMilliseconds()
        runCatching { source.myBooking().getOrThrow() }
            .onSuccess {
                // 查询期间用户又操作过，这份是操作之前的；操作之后另有一次刷新
                if (actions != before) return
                // 宿主收到 onBookingChanged 后按同一条规则合并自己存的那份，这里只管页面上的
                bookingTimer = LibraryCountdownRules.reconcile(it, bookingTimer, Clock.System.now().toEpochMilliseconds())
                myBookingAt = askedAt
                myBooking = it
                myBookingKnown = true
                myBookingFailed = false
                rememberBookedSeat(it)
                // 预约没了（取消、过期、在别处取消）：「人在座位前」跟着作废，不然下一单远程约座会被当成人已在座
                if (it == null || it.statusText in INACTIVE_BOOKING_STATUSES) bookedAtDesk = false
            }
            .onFailure { myBookingFailed = true }
    }

    private var pendingPick by mutableStateOf<LibraryFocus.Target?>(null)
    private var listReadyArea by mutableStateOf<String?>(null)
    private var planPickReady by mutableStateOf(false)

    /** 只有当前视图已取到目标区域的数据，页面才可以消费定位。 */
    val confirmedPick: LibraryFocus.Target? get() =
        pendingPick?.takeIf { target -> target.seatId?.let { containsPickSeat(target.areaCode, it) } == true }

    private fun containsPickSeat(areaCode: String, seatId: String): Boolean? {
        if (areaCode != selectedAreaCode) return null
        return if (viewMode == VIEW_PLAN) {
            planLayout?.takeIf { planPickReady && planAreaCode == areaCode }?.seats?.any { it.seatId == seatId }
        } else {
            seats.takeIf { listReadyArea == areaCode }?.any { it.seatId == seatId }
        }
    }

    private fun checkPendingPick() {
        val pick = pendingPick ?: return
        val seatId = pick.seatId ?: return
        if (containsPickSeat(pick.areaCode, seatId) == false) pickNotFound(seatId)
    }

    fun consumePick(target: LibraryFocus.Target) {
        if (pendingPick === target) pendingPick = null
    }

    val currentListSeats: List<SeatInfo> get() =
        seats.takeIf { !isLoading && listReadyArea == selectedAreaCode }.orEmpty()

    /** 历史座位仅作只读推荐，演示模式不读取真实预约记录。 */
    suspend fun readLastSeatRecommendation(): SeatSuggestion? {
        if (demo || !myBookingKnown || myBooking != null || campusSwitching) return null
        val last = LibraryLastSeat.load(account)?.takeIf { it.campusId == campus.id } ?: return null
        val currentCampus = campus
        val states = try {
            if (source.hasSeatPlan) source.seatLayout(last.areaCode).seats.associate { it.seatId to SeatOccupancy.of(it) }
            else (source.seats(last.areaCode) as? SeatResult.Success)?.seats?.associate { it.seatId to SeatOccupancy.of(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        return suggestSeat(last, currentCampus, states).takeIf { campus == currentCampus && myBooking == null }
    }

    /** 在自助机等别处约的座位也记成上次预约：区域名在本层对得上码才记。 */
    private fun rememberBookedSeat(booking: MyBookingInfo?) {
        val seat = booking?.seatId?.takeIf { it.isNotBlank() } ?: return
        if (source.isForeignArea(booking.area)) return
        val code = floorAreas.entries.firstOrNull { it.value == booking.area }?.key ?: return
        LibraryLastSeat.save(LastSeat(campus.id, code, seat), account)
    }

    /** 只定位并选中，预约仍由页面现有的按钮和确认框发起。 */
    fun pickSeat(areaCode: String, seatId: String, floorHint: String? = null) {
        val target = LibraryFocus.Target(campus.id, areaCode, seatId, pick = true)
        pendingPick = target
        val knownFloor = loadedFloorCode?.takeIf { areaCode in floorAreas }
        when {
            // 楼层切换在途时，旧区域列表还在，不能把它当成新楼层的数据。
            knownFloor != null && (selectedFloorCode != knownFloor || floorJob?.isActive == true) ->
                loadFloor(knownFloor, preferArea = areaCode)
            areaCode == selectedAreaCode -> checkPendingPick()
            areaCode in floorAreas -> {
                selectArea(areaCode)
                checkPendingPick()
            }
            else -> viewModelScope.launch {
                val floor = floorHint ?: LibraryQrArea.byCode(areaCode)?.floorCode ?: try {
                    source.warmCampusAreas(campus)
                    source.floorOfArea(areaCode)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (pendingPick !== target || campus.id != target.campusId) return@launch
                if (floor != null && floor in campus.floorCodes) {
                    loadFloor(floor, preferArea = areaCode)
                } else {
                    pickNotFound(seatId)
                    if (floorAreas.isEmpty()) loadFloor(campus.floorCodes.first(), remember = false)
                }
            }
        }
    }

    private fun pickNotFound(seatId: String) {
        pendingPick = null
        bookingResult = BookResult(false, LibraryStrings.current.seatAreaNotFound(seatId))
    }

    fun pickFavorite(seat: FavoriteSeat) {
        val area = seat.areaCode ?: return
        val location = favoriteLocation(seat)
        val target = LibraryCampus.byId(location?.campusId) ?: campus
        val floor = location?.floorCode?.takeIf { it in target.floorCodes }
        if (target == campus) pickSeat(area, seat.seatId, floor)
        else if (source.canBook) switchCampus(target) { pickSeat(area, seat.seatId, floor) }
    }

    var isLoadingBooking by mutableStateOf(false); private set

    var savedFavorites by mutableStateOf(LibraryFavorites.read(demo)); private set
    /** 当前区域里收藏的座位号。 */
    val favorites: Set<String> by derivedStateOf { LibraryFavorites.inArea(savedFavorites.keys, selectedAreaCode) }

    /** 首屏先按上次用的校区画，进页面后以账号实际的 rplace 为准。 */
    var campus by mutableStateOf(LibraryCampus.byId(prefs.getString(KEY_CAMPUS + account)) ?: LibraryCampus.DEFAULT); private set
    var campusSwitching by mutableStateOf(false); private set
    /** 进页面时账号所在的校区；null 表示没读到，不做切回。 */
    var homeCampus by mutableStateOf<LibraryCampus?>(null); private set

    var viewMode by mutableStateOf(
        if (!source.hasSeatPlan) VIEW_LIST
        // 上次存的是「平面图」但这一端没有平面图 ⇒ 落回列表，不去请求拿不到的数据
        else prefs.getString(KEY_VIEW_MODE)?.takeIf { it == VIEW_LIST || it == VIEW_PLAN } ?: VIEW_PLAN
    )
        private set
    /** 当前区域的座位布局；**只属于 [planAreaCode]**，换区域时不会留着上一区的。 */
    var planLayout by mutableStateOf<SeatLayout?>(null); private set
    var planImages by mutableStateOf<PlanImages?>(null); private set
    /**
     * [planLayout] 里的座位状态是不是这次刚拉的：换区域时先拿缓存里的位置画出结构（状态不算数，画成无状态），
     * 实时状态回来才置真，页面据此把各座位的状态淡入。
     */
    var planStatusFresh by mutableStateOf(false); private set
    var planLoading by mutableStateOf(false); private set
    var planErrorText by mutableStateOf<UiText?>(null); private set
    val planError: String? get() = planErrorText?.resolve()
    /** 平面图图片按区域缓存最近两个：来回切两个区域不重新下图。 */
    private val planImageCache = LinkedHashMap<String, PlanImages>()
    /** 各区域上次拉到的座位位置（位置基本不变）：再进这个区域时先画结构，不等网络。 */
    private val planLayoutCache = HashMap<String, SeatLayout>()
    private var planAreaCode: String? = null
    private var planGeneration = 0
    /** 进页面那一轮定校区做完了没有；之前别发按校区走的请求。 */
    private var bootstrapped = false
    var floorPlan by mutableStateOf<Pair<SeatLayout, PlanImages>?>(null); private set
    /** 初值 true：整层图没出结果前不知道要不要给区域标签，先不给，免得闪一下。 */
    var floorPlanLoading by mutableStateOf(true); private set
    private var floorPlanFor: String? = null
    private var floorPlanJob: Job? = null

    var selectedFloorCode by mutableStateOf(campus.floorCodes.first()); private set
    /** 当前楼层的「区域码 → 中文名」，顺序即学校给的顺序。 */
    var floorAreas by mutableStateOf<Map<String, String>>(emptyMap()); private set
    var selectedAreaCode by mutableStateOf(""); private set
    /** 拉楼层区域的那一轮：换校区、换楼层、刷新都开新一轮并取消旧的，旧结果不落地。 */
    private var floorJob: Job? = null
    private var floorEpoch = 0
    private var loadedFloorCode: String? = null

    init { bootstrap() }

    override fun onCleared() {
        val home = homeCampus
        if (home != null && campus != home && generation == screenGeneration) {
            // 页面作用域这时已经取消了，这一枪由实现方在页面之外的作用域里打完（见 LibrarySource.restoreCampus）
            source.restoreCampus(home) {
                if (generation == screenGeneration && pendingHome() == home) savePendingHome(null)
            }
            savePreferredCampus(home)
        }
    }

    private fun savePreferredCampus(value: LibraryCampus) = prefs.putString(KEY_CAMPUS + account, value.id)

    private fun pendingHome() = home.pending()

    private fun savePendingHome(value: LibraryCampus?) = home.remember(value)

    private fun applyCampus(value: LibraryCampus) {
        campus = value
        selectedFloorCode = value.floorCodes.first()
    }

    private suspend fun authExpired() = eventChannel.send(LibraryEvent.AuthExpired)

    /** 认账号当前校区 → 拉第一层的区域 → 拉预约信息。 */
    private fun bootstrap() = viewModelScope.launch {
        var actual = runCatching { source.campus() }.getOrNull()
        // 上次看别的校区时进程被杀，没来得及切回：先补上
        val pending = pendingHome()
        if (pending != null && actual != null && actual != pending) {
            if (runCatching { source.switchCampus(pending) }.getOrDefault(false)) actual = pending
        }
        if (pending != null && actual == pending) savePendingHome(null)
        homeCampus = pending ?: actual
        if (actual != null && actual != campus) {
            applyCampus(actual)
            savePreferredCampus(actual)
        }
        val focus = LibraryFocus.take()
        if (focus != null) focus(focus, actual) else restoreLastView(homeCampus)
        bootstrapped = true
        warmCampus()
        refreshFloorPlan()
        if (focus != null) loadMyBooking()
    }

    /** 未预约时恢复上次的校区 / 楼层 / 区域；有预约或查不到则跟学校，用默认楼层。 */
    private suspend fun restoreLastView(home: LibraryCampus?) {
        loadMyBooking()
        if (!myBookingKnown) bookingResult = BookResult(false, LibraryStrings.current.bookingUnconfirmedFollowCampus)
        val free = myBookingKnown && myBooking == null
        val last = LibraryCampus.byId(prefs.getString(KEY_LAST_CAMPUS + account))
        LibraryLastView.campusToRestore(free, last, campus)
            ?.let { target -> home?.let { switchAway(target, it) } }
        if (!free) {
            // 有预约（含已入馆）：直接打开预约所在的楼层和区域（#936）。区域名换不成代码，
            // 用记下的上次座位（在本 App 约的、或之前在本层认出过的）对上座位号才跳；对不上照旧开第一层
            val booked = myBooking?.takeIf { !source.isForeignArea(it.area) }
            val area = LibraryLastSeat.load(account)
                ?.takeIf { booked?.seatId != null && it.campusId == campus.id && it.seatId == booked.seatId }
                ?.areaCode
            val floor = area?.let { code ->
                runCatching { source.warmCampusAreas(campus); source.floorOfArea(code) }.getOrNull()
                    ?: LibraryQrArea.byCode(code)?.floorCode?.takeIf { it in campus.floorCodes }
            }
            return if (floor != null) loadFloor(floor, preferArea = area, remember = false)
            else loadFloor(campus.floorCodes.first(), remember = false)
        }
        val floor = LibraryLastView.restore(prefs.getString(KEY_LAST_FLOOR + account), campus, campus.floorCodes)
            ?: campus.floorCodes.first()
        val area = LibraryLastView.decode(prefs.getString(KEY_LAST_AREA + account), campus)
        loadFloor(floor, preferArea = area)
    }

    /** 先记下 [home] 再切：切到一半被取消也能补切回去；明确失败才清掉。 */
    private suspend fun switchAway(target: LibraryCampus, home: LibraryCampus) {
        savePendingHome(home)
        when (trySwitch(target)) {
            true -> applyCampus(target)
            false -> savePendingHome(null)
            null -> Unit
        }
    }

    /** 切校区；出错时结果不明，返回 null 并按学校实际校区同步本地。 */
    private suspend fun trySwitch(target: LibraryCampus): Boolean? = try {
        source.switchCampus(target)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        runCatching { source.campus() }.getOrNull()?.takeIf { it != campus }?.let(::applyCampus)
        null
    }

    /** 页面重新进入时接别处放进信箱的定位；第一次进页由 [bootstrap] 自己取。 */
    fun takeFocus() {
        if (bootstrapped) LibraryFocus.take()?.let(::focusOn)
    }

    /** 在图书馆页里扫到座位码：和从外面扫码进来一样定位并弹出这个座位。 */
    fun focusOn(target: LibraryFocus.Target) {
        viewModelScope.launch {
            focus(target, runCatching { source.campus() }.getOrNull())
            loadMyBooking()
        }
    }

    /** 从屁岱的座位卡片或扫码进来：定位到那个区域，用平面图看。 */
    private suspend fun focus(focus: LibraryFocus.Target, actual: LibraryCampus?) {
        val target = LibraryCampus.byId(focus.campusId)
        // 首页「上次预约」推荐点进来的：只选中座位，不替用户切校区
        if (focus.pick) {
            val seatId = focus.seatId
            if (seatId != null && target == campus) pickSeat(focus.areaCode, seatId)
            else loadFloor(campus.floorCodes.first(), remember = false)
            return
        }
        if (target != null && actual != null && target != actual) switchAway(target, homeCampus ?: actual)
        // 扫码：预约只认账号当前校区，校区到位就能约；座位空不空另查一次，查到前按钮照样能点
        focus.seatId?.let { seatId ->
            if (target != null && target != campus) {
                val strings = LibraryStrings.current
                bookingResult = BookResult(false, strings.scanSwitchCampusFailed(target.localizedName(strings)))
            } else {
                val qr = LibrarySeatQr(seatId, focus.areaCode)
                scanSeat = ScanSeatPrompt(qr)
                viewModelScope.launch {
                    val status = runCatching { source.seatAvailability(qr) }.getOrNull()
                    scanSeat = scanSeat?.takeIf { it.qr == qr }?.copy(status = status, checking = false)
                }
            }
        }
        val floor = runCatching { source.warmCampusAreas(campus); source.floorOfArea(focus.areaCode) }.getOrNull()
            ?: LibraryQrArea.byCode(focus.areaCode)?.floorCode?.takeIf { it in campus.floorCodes }
        if (floor != null) {
            changeViewMode(VIEW_PLAN)
            loadFloor(floor, preferArea = focus.areaCode, remember = false)
        } else {
            loadFloor(campus.floorCodes.first(), remember = false)
        }
    }

    /** 后台把本校区所有楼层的区域名学一遍，用来判断已有预约是不是在别的校区。 */
    private fun warmCampus() {
        val target = campus
        viewModelScope.launch(Dispatchers.Default) { runCatching { source.warmCampusAreas(target) } }
    }

    fun changeViewMode(mode: String) {
        if (mode == viewMode) return
        // 本端没有平面图这一档（见 LibrarySource.hasSeatPlan）⇒ 不接受切过去，也不去拉拿不到的数据
        if (mode == VIEW_PLAN && !source.hasSeatPlan) return
        viewMode = mode
        prefs.putString(KEY_VIEW_MODE, mode)
        if (mode == VIEW_PLAN) refreshFloorPlan()
        // 另一种视图的数据这段时间没刷新过，切过去重拉
        if (selectedAreaCode.isNotEmpty()) loadArea(selectedAreaCode, force = true)
    }

    fun selectArea(code: String) {
        if (code == selectedAreaCode) return
        pendingPick?.takeIf { it.areaCode != code }?.let(::consumePick)
        selectedAreaCode = code
        if (code.isNotEmpty()) {
            prefs.putString(KEY_LAST_AREA + account, LibraryLastView.encode(campus, code))
            loadArea(code)
        }
    }

    /** 平面图的 qseatuist 自带座位状态，平面图模式下不再另查 qseat。 */
    private fun loadArea(code: String, force: Boolean = false) {
        if (viewMode == VIEW_PLAN) {
            isLoading = false
            loadPlan(code, force)
        } else {
            loadSeatsFor(code, force)
        }
    }

    fun toggleFavorite(seatId: String) {
        if (selectedAreaCode.isEmpty()) return
        savedFavorites = LibraryFavorites.toggle(selectedAreaCode, seatId, currentFavoriteLocation(), demo)
    }

    fun removeFavorite(seat: FavoriteSeat) {
        savedFavorites = LibraryFavorites.remove(seat, demo)
    }

    fun updateFavorites(change: (SavedLibraryFavorites) -> FavoriteArrangement) {
        savedFavorites = LibraryFavorites.update(demo, change)
    }

    fun currentFavoriteLocation(): FavoriteLocation {
        val area = selectedAreaCode
        val floor = source.floorOfArea(area) ?: LibraryQrArea.byCode(area)?.floorCode ?: selectedFloorCode
        return FavoriteLocation(campus.id, floor, floorAreas[area] ?: source.areaNameOf(area))
    }

    fun favoriteLocation(seat: FavoriteSeat): FavoriteLocation? {
        val area = seat.areaCode ?: return null
        val saved = savedFavorites.arrangement.locations[seat.key]
        val known = LibraryQrArea.byCode(area)
        val floor = source.floorOfArea(area) ?: saved?.floorCode ?: known?.floorCode.orEmpty()
        val areaName = source.areaNameOf(area).takeIf { it != area } ?: saved?.areaName ?: known?.areaLabel ?: area
        val owner = saved?.campusId ?: LibraryQrArea.campusOf(area).id
        return FavoriteLocation(owner, floor, areaName)
    }

    fun canLinkLegacy(seat: FavoriteSeat): Boolean {
        if (seat.areaCode != null || selectedAreaCode.isEmpty() || isLoading || campusSwitching) return false
        return if (viewMode == VIEW_PLAN && source.hasSeatPlan) {
            planAreaCode == selectedAreaCode && planStatusFresh &&
                planLayout?.seats?.any { it.seatId == seat.seatId } == true
        } else lastLoadedAreaCode == selectedAreaCode && seats.any { it.seatId == seat.seatId }
    }

    fun linkLegacy(seat: FavoriteSeat) {
        if (!canLinkLegacy(seat)) return
        savedFavorites = LibraryFavorites.linkLegacy(seat, selectedAreaCode, currentFavoriteLocation(), demo)
    }

    fun favoriteAvailabilityCandidates(seats: List<FavoriteSeat>): List<FavoriteSeat> =
        seats.filter { it.areaCode != null && favoriteLocation(it)?.campusId == campus.id }

    /** 每个区域仅查一次；回报整个区域的查询结果，包括取不到状态的座位。 */
    suspend fun readFavoriteAvailability(
        seats: List<FavoriteSeat>,
        onGroup: (keys: List<String>, availability: Map<String, Boolean>) -> Unit,
    ) {
        val target = campus
        for ((area, entries) in favoriteAvailabilityCandidates(seats).groupBy { it.areaCode }) {
            if (area == null || campus != target || campusSwitching) return
            val result = try {
                source.seats(area)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is SessionExpiredFailure) {
                    authExpired()
                    return
                }
                null
            }
            if (campus != target || campusSwitching) return
            if (result is SeatResult.AuthError) {
                authExpired()
                return
            }
            val states = (result as? SeatResult.Success)?.seats.orEmpty().associate { it.seatId to it.available }
            onGroup(entries.map { it.key }, entries.mapNotNull { seat ->
                states[seat.seatId]?.let { seat.key to it }
            }.toMap())
        }
    }

    /**
     * 拉一个区域的座位列表。代次保证只有最后一次请求落地：先点 A 再点 B，A 后回来也不会盖掉 B。
     * [quiet]：约座之后的静默刷新——不出加载态，失败保留原列表，不把已经成功的约座结果搅成报错。
     */
    /** 返回这次加载的协程（不用加载时为 null），约前核对要等它落地。 */
    private fun loadSeatsFor(areaCode: String, force: Boolean = false, quiet: Boolean = false): Job? {
        if (!force && lastLoadedAreaCode == areaCode) return null
        // 换了区域：上一区的座位先收起来，不然加载期间长按收藏会记到新区域名下
        if (lastLoadedAreaCode != areaCode) seats = emptyList()
        lastLoadedAreaCode = areaCode
        val generation = ++seatGeneration
        if (!quiet) {
            listReadyArea = null
            isLoading = true
            errorText = null
        }
        return viewModelScope.launch {
            try {
                val result = source.seats(areaCode)
                if (generation != seatGeneration || selectedAreaCode != areaCode) return@launch
                applySeats(result, quiet = quiet)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 座位必须是此刻的：登录失效也和别的失败一样清掉、写明原因（下面平面图、楼层两处同）
                if (generation == seatGeneration && !quiet) {
                    seats = emptyList()
                    errorText = FriendlyError.uiText(e) { LibraryStrings.of(it).actionLoadSeats }
                }
                if (e is SessionExpiredFailure) authExpired()
            }
            if (generation == seatGeneration) isLoading = false
        }
    }

    /** [quiet]：约座后的静默刷新。它失败只留着原列表，不把整页换成错误页（约座已经成了）。 */
    private fun applySeats(result: SeatResult, quiet: Boolean) {
        when (result) {
            is SeatResult.Success -> {
                seats = result.seats
                areaStatsMap = result.areaStatsMap
                errorText = null
                statusVersion++
                listLanded++
                listReadyArea = selectedAreaCode
                if (viewMode == VIEW_LIST) checkPendingPick()
            }
            is SeatResult.AuthError -> if (!quiet) { seats = emptyList(); errorText = UiText.raw(result.message) }
            is SeatResult.Error -> if (!quiet) { seats = emptyList(); errorText = UiText.raw(result.message) }
        }
    }

    /**
     * 座位位置 / 状态每次都拉（状态会变），图片按区域缓存；状态图缺了只是那几种座位改用色块画。
     * [quiet] 同 [loadSeatsFor]：约座后的刷新失败时留着原图。
     */
    /** 返回这次加载的协程（不用加载时为 null），约前核对要等它落地。 */
    fun loadPlan(areaCode: String, force: Boolean = false, quiet: Boolean = false): Job? {
        if (areaCode.isEmpty()) return null
        // 本端没有座位布局/底图端点（见 LibrarySource.hasSeatPlan）⇒ 不去请求拿不到的数据
        if (!source.hasSeatPlan) return null
        if (!force && planAreaCode == areaCode && planLayout != null && planStatusFresh &&
            (planImages != null || hasPlanMap(areaCode))) return null
        val gen = ++planGeneration
        // 换区域：绝不留着上一区的布局和底图（新区域的标注配上旧区的数据，会先闪原图、或凑出一张错的重绘图再跳回）。
        // 有缓存就先用缓存的位置画结构，状态等这次拉回来再淡入；没有缓存就等几何就绪再整张淡入。
        if (planAreaCode != areaCode) {
            planLayout = planLayoutCache[areaCode]
            planImages = planImageCache[areaCode]
            planStatusFresh = false
        }
        planAreaCode = areaCode
        planPickReady = false
        planLoading = true
        planErrorText = null
        // 平面图模式下页面优先画 errorMessage：切校区、拉楼层留下的那条不清掉，平面图加载成了也出不了错误页
        if (!quiet) errorText = null
        // 有标注的区域按标注重绘，不必等学校底图；底图照样拉（切原图、缩略图用）
        val redrawn = hasPlanMap(areaCode)
        return viewModelScope.launch {
            try {
                // 底图和座位分开落地：谁先到谁先用。四张状态图随后补：一起并发拉会占满 WebVPN 的连接，
                // 紧接着点「预约」要排在图片后面。
                // Default（不是 IO）：这一段里既有网络也有**解码位图**这种纯 CPU 活，
                // 只要不在主线程就行；真正的阻塞 IO 由实现方包在自己的调度器上。
                coroutineScope {
                    val planMapJob = async {
                        if (redrawn) {
                            try {
                                loadPlanMap(areaCode)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                        } else null
                    }
                    val imagesJob = async(Dispatchers.Default) {
                        planImageCache[areaCode] ?: runCatching {
                            val base = source.planBase(areaCode)
                                ?: throw PlanLoadException(UiText.dynamic { LibraryStrings.of(it).noPlanForArea })
                            decodePlanImages(base, emptyMap())
                                ?: throw PlanLoadException(UiText.dynamic { LibraryStrings.of(it).planDecodeFailed })
                        }.let { r -> if (redrawn) r.getOrNull() else r.getOrThrow() }
                    }
                    val layout = withContext(Dispatchers.Default) { source.seatLayout(areaCode) }
                    if (gen != planGeneration || selectedAreaCode != areaCode) return@coroutineScope
                    if (redrawn) {
                        planMapJob.await()
                        if (gen != planGeneration || selectedAreaCode != areaCode) return@coroutineScope
                    }
                    planLayoutCache[areaCode] = layout
                    planLayout = layout
                    planStatusFresh = true
                    planPickReady = true
                    if (viewMode == VIEW_PLAN) checkPendingPick()
                    statusVersion++
                    planLanded++
                    areaStatsMap = source.areaStats()
                    if (layout.seats.isEmpty()) planErrorText = UiText.dynamic { LibraryStrings.of(it).planHasNoSeats }
                    if (redrawn) planLoading = false
                    val images = imagesJob.await() ?: return@coroutineScope
                    if (gen != planGeneration || selectedAreaCode != areaCode) return@coroutineScope
                    cachePlan(areaCode, images)
                    planImages = images
                    planLoading = false
                    if (images.tiles.isEmpty()) {
                        val tiles = source.planTiles(areaCode)
                        if (tiles.isNotEmpty()) {
                            val withTiles = withContext(Dispatchers.Default) { images.withTiles(tiles) }
                            if (gen == planGeneration && planImages === images) {
                                planImages = withTiles
                                planImageCache[areaCode] = withTiles
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == planGeneration && !quiet) {
                    planLayout = null; planImages = null
                    planErrorText = if (e is PlanLoadException) e.uiText else FriendlyError.uiText(e) { LibraryStrings.of(it).actionLoadPlan }
                }
                if (e is SessionExpiredFailure) authExpired()
            }
            if (gen == planGeneration) planLoading = false
        }
    }

    private fun cachePlan(areaCode: String, images: PlanImages) {
        planImageCache.remove(areaCode)
        planImageCache[areaCode] = images
        while (planImageCache.size > 2) planImageCache.remove(planImageCache.keys.first())
    }

    /**
     * 「切换区域」弹窗里浏览的一层：区域名单与整层图。弹窗里切楼层只是看，**不动页面**；
     * 各层缓存在 [floorPreviews]，打开弹窗时整校区预取，来回切不再等网络。
     *
     * [areas] = null 还在拉；[plan] = null 且 [planDone] 为真 = 这一层没有整层图（或本端没有这一档）。
     */
    class FloorPreview(
        val areas: Map<String, String>? = null,
        val plan: Pair<SeatLayout, PlanImages>? = null,
        val planDone: Boolean = false,
    )

    val floorPreviews = androidx.compose.runtime.mutableStateMapOf<String, FloorPreview>()
    private var previewCampus: LibraryCampus? = null

    /** 打开「切换区域」弹窗：把这个校区每一层的区域和整层图都预取一遍（已有的不重拉）。 */
    fun prefetchFloors() {
        if (previewCampus != campus) {
            floorPreviews.clear()
            previewCampus = campus
        }
        val campusAt = campus
        campus.floorCodes.forEach { code ->
            if (floorPreviews.containsKey(code)) return@forEach
            floorPreviews[code] = FloorPreview()
            viewModelScope.launch {
                val areas = if (code == selectedFloorCode && floorAreas.isNotEmpty()) floorAreas
                else runCatching { source.areas(code) }.getOrNull().orEmpty()
                if (campus != campusAt) return@launch
                floorPreviews[code] = FloorPreview(areas, planDone = !source.hasSeatPlan)
                if (!source.hasSeatPlan) return@launch
                val plan = if (code == floorPlanFor && floorPlan != null) floorPlan else withContext(Dispatchers.Default) {
                    runCatching {
                        val layout = source.seatLayout(code)
                        val img = source.planBase(code)?.let { decodePlanImages(it, emptyMap()) }
                        if (img == null || layout.seats.isEmpty()) null else layout to img
                    }.getOrNull()
                }
                if (campus != campusAt) return@launch
                floorPreviews[code] = FloorPreview(areas, plan, planDone = true)
            }
        }
    }

    /** 整层的平面图（区域矩形 + 楼层底图），平面图模式下换楼层时拉一次；拿不到就不显示。 */
    private fun refreshFloorPlan() {
        if (viewMode != VIEW_PLAN || !bootstrapped) return
        // 同上：没有布局/底图端点的端不发这一枪
        if (!source.hasSeatPlan) return
        val code = selectedFloorCode
        if (floorPlanFor == code && floorPlan != null) return
        floorPlanJob?.cancel()
        floorPlan = null
        floorPlanFor = code
        floorPlanLoading = true
        floorPlanJob = viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    val layout = source.seatLayout(code)
                    val bytes = source.planBase(code)
                    val img = bytes?.let { decodePlanImages(it, emptyMap()) }
                    if (img == null || layout.seats.isEmpty()) null else layout to img
                }.getOrNull()
            }
            if (floorPlanFor == code) { floorPlan = result; floorPlanLoading = false }
        }
    }

    fun reload(force: Boolean = true) {
        val code = selectedAreaCode
        if (code.isEmpty() || floorAreas.isEmpty()) { loadFloor(selectedFloorCode); return }
        loadArea(code, force)
    }

    /** 拉一层的区域列表并选中第一个可用区域；换校区、换楼层都走这里。 */
    fun loadFloor(floorCode: String, preferArea: String? = null, remember: Boolean = true) {
        pendingPick?.takeIf { it.areaCode != preferArea }?.let(::consumePick)
        if (pendingPick != null) {
            listReadyArea = null
            planPickReady = false
        }
        selectedFloorCode = floorCode
        if (remember) prefs.putString(KEY_LAST_FLOOR + account, LibraryLastView.encode(campus, floorCode))
        isLoading = true
        refreshFloorPlan()
        // 连点两层：只认最后一层。旧的那轮取消，万一已经回来了也过不了下面的代次核对
        floorJob?.cancel()
        val epoch = ++floorEpoch
        val campusAt = campus
        val areaAtStart = selectedAreaCode
        floorJob = viewModelScope.launch {
            fun stale() = epoch != floorEpoch || campus != campusAt || selectedFloorCode != floorCode
            try {
                // 刚切过校区时学校偶尔还按旧校区回空的，隔一下再问一次
                val result = source.areas(floorCode).ifEmpty { delay(800); source.areas(floorCode) }
                if (stale()) return@launch
                // 还是空：多半是页面上的校区和账号实际校区对不上了（qspace 只按账号校区回），跟过去
                if (result.isEmpty()) {
                    val actual = runCatching { source.campus() }.getOrNull()
                    if (actual != null && actual != campus) {
                        applyCampus(actual)
                        savePreferredCampus(actual)
                        warmCampus()
                        loadFloor(actual.floorCodes.first())
                        return@launch
                    }
                }
                if (stale()) return@launch
                loadedFloorCode = floorCode
                floorAreas = result
                pendingPick?.takeIf { it.areaCode == preferArea && preferArea !in result }?.seatId?.let(::pickNotFound)
                errorText = if (result.isEmpty()) UiText.dynamic { LibraryStrings.of(it).noAreasOnFloor } else null
                // 等区域列表时用户已经手动点了这一层的某个区域，就留在那儿
                val picked = selectedAreaCode.takeIf { it != areaAtStart && it in result }
                val code = picked ?: preferArea?.takeIf { it in result }
                    ?: result.keys.firstOrNull { source.areaStats()[it]?.isOpen != false }
                    ?: result.keys.firstOrNull().orEmpty()
                selectedAreaCode = code
                if (code.isEmpty()) {
                    seats = emptyList()
                    isLoading = false
                } else {
                    // 换走一层再换回来时区域码相同，也要强制拉一次
                    loadArea(code, force = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!stale()) {
                    floorAreas = emptyMap()
                    seats = emptyList()
                    errorText = FriendlyError.uiText(e) { LibraryStrings.of(it).actionLoadFloor }
                }
                if (e is SessionExpiredFailure) authExpired()
                if (!stale()) isLoading = false
            }
        }
    }

    /** 换校区会改账号资料里的 rplace，所以只在用户点校区标签时做。 */
    fun switchCampus(target: LibraryCampus, onSwitched: (() -> Unit)? = null) {
        if (target == campus || campusSwitching) return
        campusSwitching = true
        viewModelScope.launch {
            val home = homeCampus
            val wasHome = campus == home
            if (home != null && target != home) savePendingHome(home)
            val ok = trySwitch(target)
            if (ok == true || campus == target) {
                applyCampus(target)
                savePreferredCampus(target)
                prefs.putString(KEY_LAST_CAMPUS + account, target.id)
                if (target == home) savePendingHome(null)
                floorAreas = emptyMap()
                selectedAreaCode = ""
                seats = emptyList()
                areaStatsMap = emptyMap()
                lastLoadedAreaCode = null
                listReadyArea = null
                loadedFloorCode = null
                planPickReady = false
                planLayout = null; planImages = null; planAreaCode = null; planStatusFresh = false
                warmCampus()
                if (onSwitched == null) loadFloor(target.floorCodes.first()) else onSwitched()
            } else {
                if (ok == false && wasHome) savePendingHome(null)
                // 当前校区的数据还能用：只出提示条，不把整页换成错误页
                val strings = LibraryStrings.current
                val campusName = target.localizedName(strings)
                bookingResult = BookResult(
                    false,
                    if (ok == null) strings.switchCampusUnconfirmed(campusName)
                    else strings.switchCampusFailed(campusName),
                )
            }
            campusSwitching = false
        }
    }

    fun refreshMyBooking() {
        isLoadingBooking = true
        viewModelScope.launch {
            loadMyBooking()
            isLoadingBooking = false
        }
    }

    /**
     * 预约 / 换座 / 取消后只刷新一轮：当前区域的座位（平面图模式刷平面图）+ 我的预约。
     * 座位走和切区域同一条带代次的加载：刷新途中用户换了区域，旧区域的结果不会写到新区域上。
     */
    private suspend fun refreshAfterBooking() {
        val areaCode = selectedAreaCode
        val seatsJob = if (areaCode.isEmpty()) null
        else if (viewMode == VIEW_PLAN) loadPlan(areaCode, force = true, quiet = true)
        else loadSeatsFor(areaCode, force = true, quiet = true)
        loadMyBooking()
        // 等座位真落地再算刷新完（约前核对靠这个判断「拉回来了没有」）
        seatsJob?.join()
    }

    /** 在别的校区约成了：账号就留在这个校区，离开页面时不再切回。 */
    private fun adoptCampusIfBooked(result: BookResult) {
        if (result.success) {
            homeCampus = campus
            savePendingHome(null)
        }
    }

    private fun areaFor(seatId: String, areaOverride: String?): String? = areaOverride
        ?: selectedAreaCode.takeIf { it.isNotEmpty() }
        ?: guessAreaCode(seatId)

    fun book(seatId: String, areaOverride: String? = null) = seatAction(seatId, areaOverride, { LibraryStrings.of(it).actionBookSeat }) { area ->
        source.bookSeat(seatId, area, autoSwap = true)
    }

    /**
     * 扫座位码约座：除了 [book] 那一套，还要记下「人就在这个座位前」。
     *
     * 自动勿扰靠这个标记区分两种「已预约」：坐在座位前扫的（人已入座，该开勿扰）
     * 和在宿舍远程约的（人不在馆，不该开）。标记只对真约成的那一次生效，
     * 约失败就作废——不然人还站在馆外，勿扰先挂上了。
     */
    fun bookAtDesk(seatId: String, areaOverride: String? = null) =
        seatAction(seatId, areaOverride, { LibraryStrings.of(it).actionBookSeat }, atDesk = true) { area ->
            source.bookSeat(seatId, area, autoSwap = true)
        }

    /** 已有预约时直接换座（/updateseat/），不走 /seat/ 的检测。[atDesk] 同 [bookAtDesk]：扫码换过来的，人就在座位前。 */
    fun swap(seatId: String, areaOverride: String? = null, atDesk: Boolean = false) =
        seatAction(seatId, areaOverride, { LibraryStrings.of(it).actionSwapSeat }, atDesk = atDesk) { area -> source.swapSeat(seatId, area) }

    /**
     * 确认框里这个座位核对到哪一步：要约的座位得在当前加载好的数据里对得上（区域一致、不在加载、座位还在且空闲）
     * 才能点「确认」；提交中、切校区时也不行。别的区域的座位（扫码进来的）不在当前数据里，交给服务端判。
     */
    fun confirmState(c: SeatConfirm): ConfirmState {
        if (isBooking || campusSwitching || confirmRechecking) return ConfirmState.Checking
        if (confirmUnverified && c.areaCode == selectedAreaCode) return ConfirmState.Unverified
        if (c.areaCode.isEmpty() || c.areaCode != selectedAreaCode) return ConfirmState.Ready
        val plan = viewMode == VIEW_PLAN && source.hasSeatPlan
        val loaded = if (plan) !planLoading && planAreaCode == c.areaCode && planLayout != null else !isLoading
        if (!loaded) return ConfirmState.Checking
        val free = if (plan) planLayout?.seats?.any { it.seatId == c.seatId && it.available } == true
        else seats.any { it.seatId == c.seatId && it.available }
        return if (free) ConfirmState.Ready else ConfirmState.Taken
    }

    /** 确认框那一行：校区 · 楼层 · 区域 · 座号。 */
    fun confirmSummary(c: SeatConfirm, strings: LibraryStringsTable = LibraryStrings.current): String {
        val floor = if (c.areaCode in floorAreas) selectedFloorCode
        else LibraryQrArea.byCode(c.areaCode)?.floorCode?.takeIf { it in campus.floorCodes }
        val area = floorAreas[c.areaCode] ?: source.areaNameOf(c.areaCode)
        return listOfNotNull(
            campus.localizedName(strings),
            floor?.let { campus.localizedFloorLabel(it, strings) },
            area,
            c.seatId,
        ).joinToString(" · ")
    }

    private fun seatAction(
        seatId: String,
        areaOverride: String?,
        actionLabel: (ResolvedLanguage) -> String,
        atDesk: Boolean = false,
        call: suspend (String) -> BookResult,
    ) {
        // 上一单还没回来就不收第二单：刷新期间连点会变成连环换座
        if (isBooking) return
        val area = areaFor(seatId, areaOverride) ?: run { bookingResult = BookResult(false, LibraryStrings.current.cannotDetermineArea); return }
        isBooking = true
        bookingResult = null
        viewModelScope.launch {
            try {
                val result = call(area)
                bookingResult = result
                if (result.success) {
                    LibraryLastSeat.save(LastSeat(campus.id, area, seatId), account)
                    val areaName = floorAreas[area] ?: source.areaNameOf(area)
                    acted(LibraryCountdownRules.timerForLocalBooking(seatId, areaName, Clock.System.now().toEpochMilliseconds()))
                }
                adoptCampusIfBooked(result)
                // 「人在座位前」只在这次真约成时成立；失败则作废。
                // 换座（atDesk=false）但成功、且原来就是扫码约上的，人还在馆里，保留标记。
                bookedAtDesk = result.success && (atDesk || bookedAtDesk)
                // 结果一出来就放开按钮，刷新放后面
                isBooking = false
                if (result.success) delay(400)
                refreshAfterSeatAction()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                bookedAtDesk = false
                bookingResult = BookResult(false, FriendlyError.of(e, actionLabel(AppLocale.current)))
                // 请求本身出错（断网、超时）也重拉一次：请求可能已经到了学校那边，界面要以学校为准
                isBooking = false
                refreshAfterSeatAction()
            }
            // 不在这里再写 isBooking = false：两条路径在等刷新之前都已放开，
            // 等刷新期间用户可能又提交了一单，这里再清会把那一单的标记抹掉
        }
    }

    /**
     * 约座 / 换座 / 签到之后的刷新。它失败（会话过期、网络抖一下）不能把已经成功的结果改成「失败」：
     * 用户会以为没约上再约一次，autoSwap 还会把刚约到的座换掉。刷新失败只记日志，界面下次进来再取。
     */
    private suspend fun refreshAfterSeatAction() {
        try {
            refreshAfterBooking()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            com.xjtu.toolbox.platform.Log.w("LibraryViewModel", "refresh after seat action failed", e)
        }
    }

    fun executeAction(label: String, url: String) {
        if (isBooking) return
        isBooking = true
        viewModelScope.launch {
            try {
                val result = source.action(url)
                bookingResult = BookResult(result.success, "$label: ${result.message}")
                if (result.success && result.verified) {
                    when {
                        label.contains("取消") || label.contains("退座") -> { // l10n-ignore
                            bookedAtDesk = false
                            acted(null)
                        }
                        label.contains("签到") || label.contains("返回") -> acted(null) // l10n-ignore
                        label.contains("离开") -> acted( // l10n-ignore
                            myBooking?.seatId?.takeIf { it.isNotBlank() }?.let { seatId ->
                                LibraryCountdownRules.timerForLocalLeave(
                                    seatId = seatId,
                                    area = myBooking?.area,
                                    nowEpochMs = Clock.System.now().toEpochMilliseconds(),
                                )
                            } ?: bookingTimer,
                        )
                        else -> acted(bookingTimer)
                    }
                } else if (result.success) {
                    if (label.contains("取消") || label.contains("退座")) bookedAtDesk = false // l10n-ignore
                    acted(bookingTimer)
                }
                refreshAfterSeatAction()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                bookingResult = BookResult(false, FriendlyError.of(e, label))
            }
            isBooking = false
        }
    }
}

private class PlanLoadException(val uiText: UiText) : RuntimeException()

/** 待确认的约座：座位、它所在的区域码，以及是不是在座位前扫码约的（见 [LibraryViewModel.bookAtDesk]）。 */
internal data class SeatConfirm(val seatId: String, val areaCode: String, val atDesk: Boolean = false)

/** [Unverified]：核对没拉到新状态，不说「可以约」，但也不拦——提交后以学校的判断为准。 */
internal enum class ConfirmState { Checking, Ready, Taken, Unverified }
