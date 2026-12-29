package com.xjtu.toolbox.venue

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.nav.PendingBrowserReturn
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

internal sealed interface VenuePage {
    data object VenueList : VenuePage
    data object SlotSelection : VenuePage
}

internal sealed interface VenueEvent {
    data object AuthExpired : VenueEvent
    data class Message(val text: String) : VenueEvent
}

/** 场馆预订：列表→ 选时段→ 验证码→ 下单，外加订单分页和取消。 */
internal class VenueViewModel(
    /** 本端的取数 + 收藏实现（Android = `AppVenueSource`，Web = `CampusVenueApi`）。 */
    private val source: VenueSource,
    private val payment: PendingBrowserReturn = PendingBrowserReturn(),
    private val pages: com.xjtu.toolbox.cache.SavedPages? = null,
    private val orderOwner: String? = AccountContext.activeAccountId,
) : ViewModel() {
    private val eventChannel = Channel<VenueEvent>(Channel.BUFFERED)
    val events = eventChannel.receiveAsFlow()

    var page by mutableStateOf<VenuePage>(VenuePage.VenueList); private set

    var venues by mutableStateOf<List<Venue>>(emptyList()); private set
    var venueLoading by mutableStateOf(true); private set
    /** 正显示着上次的场馆列表、订单，各是什么时候的。空闲时段不存：看着空着的可能早被订了。 */
    var venuesSavedAt by mutableStateOf<Long?>(null); private set
    var ordersSavedAt by mutableStateOf<Long?>(null); private set
    var venueRefreshing by mutableStateOf(false); private set
    var venueError by mutableStateOf<String?>(null); private set
    var favoriteIds by mutableStateOf<Set<Int>>(emptySet()); private set

    var selectedVenue by mutableStateOf<Venue?>(null); private set
    var selectedDate by mutableStateOf(todayOnCampus()); private set
    var availableSlots by mutableStateOf<List<AreaSlot>>(emptyList()); private set
    var slotsLoading by mutableStateOf(false); private set
    var slotsRefreshing by mutableStateOf(false); private set
    var slotsError by mutableStateOf<String?>(null); private set
    var selectedSlots by mutableStateOf<Set<AreaSlot>>(emptySet()); private set
    private var slotsJob: Job? = null

    var showCaptcha by mutableStateOf(false); private set
    var bookingInProgress by mutableStateOf(false); private set
    /** 这张验证码已经交出去了：弹窗退场动画期间保持「正在预订」，不回闪成滑块。 */
    var bookingSubmitted by mutableStateOf(false); private set
    var bookingResult by mutableStateOf<BookingResult?>(null); private set
    var captchaData by mutableStateOf<CaptchaData?>(null); private set
    var captchaLoading by mutableStateOf(false); private set
    var captchaError by mutableStateOf<String?>(null); private set
    var captchaNotice by mutableStateOf<String?>(null); private set
    private var pendingOrder: PendingOrder? = null
    // 每次加载 / 关闭验证码都递增，丢弃旧协程的结果，免得换图后旧请求的结果顶掉新图
    private var captchaToken = 0

    /** null = 还没拉到过；空列表 = 拉到了，确实没订过。 */
    var orders by mutableStateOf<List<OrderInfo>?>(null); private set
    var ordersLoading by mutableStateOf(false); private set
    var ordersLoadingMore by mutableStateOf(false); private set
    var ordersError by mutableStateOf<String?>(null); private set
    var ordersHasMore by mutableStateOf(false); private set
    var orderActionLoading by mutableStateOf(false); private set
    private var nextOrderPage = 1
    private var paymentPageLimit = 1
    private var returningOrderId: String? = null

    init {
        loadVenues()
        loadFavorites()
    }

    private fun send(event: VenueEvent) { viewModelScope.launch { eventChannel.send(event) } }

    fun loadVenues(silent: Boolean = false) {
        if (silent) venueRefreshing = true else venueLoading = true
        venueError = null
        viewModelScope.launch {
            try {
                if (venues.isEmpty()) pages?.read<List<Venue>>(VENUES_PAGE)?.takeIf { it.value.isNotEmpty() }?.let { last ->
                    if (!isActive || !payment.isCurrent()) return@launch
                    venues = last.value
                    venuesSavedAt = last.at
                }
                venues = source.venues()
                venuesSavedAt = null
                pages?.write(VENUES_PAGE, venues)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is SessionExpiredFailure) send(VenueEvent.AuthExpired)
                else venueError = FriendlyError.of(e, CampusStrings.current.venueActionLoadVenues)
            } finally {
                venueLoading = false
                venueRefreshing = false
            }
        }
    }

    /** 收藏读一次。 */
    private fun loadFavorites() {
        viewModelScope.launch {
            favoriteIds = try {
                source.favorites()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptySet()
            }
        }
    }

    /** 切换收藏。 */
    fun toggleFavorite(venue: Venue) {
        val nowFavorite = venue.id !in favoriteIds
        favoriteIds = if (nowFavorite) favoriteIds + venue.id else favoriteIds - venue.id
        val strings = CampusStrings.current
        send(VenueEvent.Message(if (nowFavorite) strings.venueFavAddedToast(venue.name) else strings.venueFavRemovedToast(venue.name)))
        viewModelScope.launch {
            try {
                val isFavorite = source.toggleFavorite(venue.id)
                favoriteIds = if (isFavorite) favoriteIds + venue.id else favoriteIds - venue.id
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                send(VenueEvent.Message(FriendlyError.of(e, CampusStrings.current.venueActionFavorite)))
            }
        }
    }

    fun openVenue(venue: Venue) {
        selectedVenue = venue
        // 各场馆可订天数不同：上一个场馆选的日期在这里没有时回到今天，不然标签亮的是今天、查和订的是另一天
        val today = todayOnCampus()
        if (selectedDate !in today..today.plus(venue.bookableDays - 1, DateTimeUnit.DAY)) selectedDate = today
        page = VenuePage.SlotSelection
        loadSlots()
    }

    fun closeVenue() {
        page = VenuePage.VenueList
        selectedSlots = emptySet()
    }

    fun selectDate(date: LocalDate) {
        if (date == selectedDate) return
        selectedDate = date
        selectedSlots = emptySet()
        if (selectedVenue != null && page == VenuePage.SlotSelection) loadSlots()
    }

    /** 选中/取消一个时段。只读端（[VenueSource.canBook] = false）屏上根本不给勾，这里再兜一层。 */
    fun toggleSlot(slot: AreaSlot) {
        if (!source.canBook) return
        // 结束时间已过的时段不能订（屏上也不给点，这里再兜一层）
        if (slot !in selectedSlots && slot.hasEnded(com.xjtu.toolbox.util.nowOnCampus())) return
        selectedSlots = if (slot in selectedSlots) selectedSlots - slot else selectedSlots + slot
    }

    /** [silent] = 同一场馆同一天的下拉刷新，列表和已选留着；否则（换场馆、换日期、重试）整份重来。 */
    fun loadSlots(silent: Boolean = false) {
        val venueId = selectedVenue?.id ?: return
        if (silent) slotsRefreshing = true else slotsLoading = true
        slotsError = null
        if (!silent) {
            selectedSlots = emptySet()
            availableSlots = emptyList()
        }
        val date = selectedDate.toString()
        // 只认最近一次：快速换日期时旧请求晚回来不能盖掉新日期
        slotsJob?.cancel()
        slotsJob = viewModelScope.launch {
            try {
                if (!payment.isCurrent()) return@launch
                val slots = source.slots(venueId, date)
                if (isActive && payment.isCurrent()) availableSlots = slots
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isActive || !payment.isCurrent()) return@launch
                if (e is SessionExpiredFailure) send(VenueEvent.AuthExpired)
                else slotsError = FriendlyError.of(e, CampusStrings.current.venueActionLoadSlots)
            } finally {
                if (isActive) {
                    slotsLoading = false
                    slotsRefreshing = false
                }
            }
        }
    }

    /** 先固定本次预订的时段，再拉验证码。 */
    fun startBooking() {
        val venue = selectedVenue ?: return
        if (!source.canBook || !payment.isCurrent() || bookingInProgress || bookingResult != null) return
        // 已选时段必须都属于当前场馆和日期，否则可能订错天
        val date = selectedDate.toString()
        if (selectedSlots.isEmpty() || selectedSlots.any { it.date != date || it.serviceid != venue.id.toString() }) {
            selectedSlots = emptySet()
            send(VenueEvent.Message(CampusStrings.current.venueSlotsInvalidToast))
            return
        }
        showCaptcha = true
        pendingOrder = null
        loadCaptcha(venue.id, selectedSlots.toList())
    }

    fun reloadCaptcha() {
        val venue = selectedVenue ?: return
        if (!showCaptcha || pendingOrder == null || bookingSubmitted || !payment.isCurrent()) return
        loadCaptcha(venue.id)
    }

    private fun loadCaptcha(venueId: Int, selections: List<AreaSlot>? = null) {
        val token = beginCaptcha()
        fun current() = token == captchaToken && showCaptcha && payment.isCurrent()
        viewModelScope.launch {
            try {
                if (!current()) return@launch
                if (selections != null) pendingOrder = source.prepareOrder(venueId, selections)
                if (!current()) return@launch
                val data = source.captcha(venueId)
                if (isActive && current()) captchaData = data
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isActive || !current()) return@launch
                if (e is SessionExpiredFailure) {
                    closeCaptcha(); send(VenueEvent.AuthExpired)
                } else {
                    captchaError = FriendlyError.of(e, CampusStrings.current.venueActionGetCaptcha)
                }
            } finally {
                if (token == captchaToken) {
                    if (payment.isCurrent()) captchaLoading = false else closeCaptcha()
                }
            }
        }
    }

    private fun beginCaptcha(): Int {
        bookingSubmitted = false
        captchaLoading = true
        captchaError = null
        captchaNotice = null
        captchaData = null
        return ++captchaToken
    }

    fun closeCaptcha() {
        showCaptcha = false
        captchaToken++
        captchaLoading = false
    }

    fun submitBooking(slider: SliderResult) {
        val order = pendingOrder ?: return
        val captcha = captchaData ?: return
        val venue = selectedVenue ?: return
        if (!payment.isCurrent() || !showCaptcha || bookingInProgress || bookingSubmitted) return
        captchaToken++
        captchaLoading = false
        bookingInProgress = true
        bookingSubmitted = true
        viewModelScope.launch {
            val result = try {
                if (!payment.isCurrent()) return@launch
                source.submitBooking(
                    serviceId = venue.id,
                    pendingOrder = order,
                    captchaId = captcha.id,
                    sliderTrackJson = slider.toJson(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 请求发出去之后断了（超时等）：单可能已经下成，不能只说「失败」让人再订一单（#1028）
                BookingResult.unknown(FriendlyError.of(e, CampusStrings.current.venueActionBook))
            } finally {
                bookingInProgress = false
            }
            if (!isActive || !payment.isCurrent()) return@launch
            bookingResult = result
            showCaptcha = false
            // 订成了、或结果说不准，都把「我的订单」拉一遍：切过去就能看到实际有没有这一单
            loadOrders(reset = true)
        }
    }

    /** 已成单或可能已成单时重新查库存，不能保留原选择直接再订。 */
    fun dismissResult() {
        val result = bookingResult ?: return
        bookingResult = null
        if ((result.success || result.outcomeUnknown) && payment.isCurrent()) {
            selectedSlots = emptySet()
            loadSlots()
        }
    }

    fun beginPayment(orderId: String): Boolean {
        if (!source.canBook || orderActionLoading) return false
        val result = bookingResult
        val payable = if (result != null) {
            result.success && result.price > 0 && result.orderId == orderId
        } else {
            orders.orEmpty().any { it.orderId == orderId && it.canPay }
        }
        if (!payable || !payment.mark(orderId)) return false
        // 网页打开期间可能已有一次后台刷新在途，以点击时已加载的范围为准。
        paymentPageLimit = if (result == null) (nextOrderPage - 1).coerceAtLeast(1) else 1
        if (result != null) dismissResult()
        return true
    }

    fun refreshAfterPayment(visible: Boolean, resumed: Boolean) {
        returningOrderId = payment.take(visible, resumed) ?: return
        // 网页里也可能取消支付。清除旧操作入口，仅从服务器读回实际状态。
        orders = emptyList()
        loadOrders(reset = true)
    }

    /** 订单：[reset] 为 true 拉第一页，保留旧列表让刷新时页面仍可操作。 */
    fun loadOrders(reset: Boolean = true) {
        if (!payment.isCurrent()) return
        if (ordersLoading || ordersLoadingMore) {
            // 正在拉的那一页可能是下单前发出的：记一笔，拉完再刷一次，新单不会漏
            if (reset) ordersStale = true
            return
        }
        if (!reset && !ordersHasMore) return
        val page = if (reset) 1 else nextOrderPage
        if (reset) { ordersLoading = true; ordersHasMore = false } else ordersLoadingMore = true
        ordersError = null
        viewModelScope.launch {
            try {
                if (!payment.isCurrent()) return@launch
                val target = returningOrderId.takeIf { reset }
                if (reset && target == null && orders == null) pages?.let { VenueOrderCache.read(it) }?.takeIf { it.value.isNotEmpty() }?.let { last ->
                    if (!isActive || !payment.isCurrent() || ordersStale) return@launch
                    orders = last.value
                    ordersSavedAt = last.at
                }
                var result = source.orders(page = page, pageSize = 20)
                if (!isActive || !payment.isCurrent() || ordersStale) return@launch
                val rows = result.orders.toMutableList()
                // 支付返回时原订单可能在第二页以后。按页回查，途中不发布可再次操作的旧状态。
                var requested = page
                while (target != null && result.hasMore && result.page == requested &&
                    requested < paymentPageLimit && result.orders.none { it.orderId == target }
                ) {
                    requested++
                    result = source.orders(page = requested, pageSize = 20)
                    if (!isActive || !payment.isCurrent() || ordersStale) return@launch
                    rows.addAll(result.orders)
                }
                ordersSavedAt = null
                orders = (if (reset) rows else orders.orEmpty() + rows).distinctBy { it.orderId }
                nextOrderPage = result.page + 1
                ordersHasMore = result.hasMore
                if (reset) {
                    returningOrderId = null
                    pages?.let { VenueOrderCache.save(it, orderOwner, rows) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isActive || !payment.isCurrent() || ordersStale) return@launch
                if (e is SessionExpiredFailure) send(VenueEvent.AuthExpired)
                else ordersError = FriendlyError.of(e, CampusStrings.current.venueActionLoadOrders)
            } finally {
                if (reset) ordersLoading = false else ordersLoadingMore = false
                if (ordersStale && isActive) {
                    ordersStale = false
                    loadOrders(reset = true)
                }
            }
        }
    }
    private var ordersStale = false

    fun loadOrdersOnce() {
        if ((orders == null || ordersSavedAt != null) && !ordersLoading) loadOrders(reset = true)
    }

    fun cancelOrder(order: OrderInfo) {
        // 只读端屏上不画「取消订单」（[VenueSource.canCancel] = false），这里再兜一层
        if (!source.canCancel || !payment.isCurrent() || !order.canCancel || order !in orders.orEmpty()) return
        // 订单已到起效时间不再允许取消（屏上也不画入口）
        if (order.hasStarted(com.xjtu.toolbox.util.nowOnCampus())) return
        if (orderActionLoading) return
        orderActionLoading = true
        viewModelScope.launch {
            try {
                if (!payment.isCurrent() || order !in orders.orEmpty()) return@launch
                val result = source.cancelOrder(order.orderId)
                if (!isActive || !payment.isCurrent()) return@launch
                if (result.success) {
                    pages?.let { withContext(NonCancellable) { VenueOrderCache.cancel(it, orderOwner, order.orderId) } }
                    orders = orders?.map { if (it.orderId == order.orderId) it.copy(status = 2) else it }
                    loadOrders(reset = true)
                }
                send(VenueEvent.Message(result.message))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isActive || !payment.isCurrent()) return@launch
                if (e is SessionExpiredFailure) send(VenueEvent.AuthExpired)
                else send(VenueEvent.Message(FriendlyError.of(e, CampusStrings.current.venueActionCancelOrder)))
            } finally {
                orderActionLoading = false
            }
        }
    }
}

private const val VENUES_PAGE = "venues"
