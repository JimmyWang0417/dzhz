package com.xjtu.toolbox.widget

import io.github.dzhz.ui.overlay.DialogButtons
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.restoreIfNeeded
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.library.LibrarySeatStore
import com.xjtu.toolbox.main.AppWindowActivity
import com.xjtu.toolbox.notification.LibraryActionReceiver
import io.github.dzhz.ui.overlay.RoundDialog
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings

/**
 * 智能卡片「取消预约」的确认框：透明窗口盖在桌面上，不进 App。
 *
 * 小组件自己弹不了对话框，只能打开一个窗口。确认后把同一份参数转给 [LibraryActionReceiver]，
 * 账号、模式对不上时由它拒绝。
 */
class SeatCancelActivity : AppWindowActivity() {

    /** 框里写的那个座位：最近一次查到的预约。确认时一起交给后台，现查到的不是它就不取消。 */
    private var seat by mutableStateOf<LibrarySeatFact?>(null)

    private fun readSeat() {
        // 从桌面冷启动时账号还没恢复，不先恢复会读到「没有账号」的那一份
        if (!DemoOptions.isActive()) AccountContext.restoreIfNeeded()
        seat = LibrarySeatStore.load(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readSeat()
    }

    /** 离开就关：留在后台的话，下次点卡片弹出来的是写着旧座位的旧框。 */
    override fun onStop() {
        super.onStop()
        showing = false
        if (!isChangingConfigurations) finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showing = true
        readSeat()
        setWindowContent {
            var show by remember { mutableStateOf(true) }
            RoundDialog(
                show = show,
                title = AppStrings.current.widgetSeatCancelTitle,
                summary = seatCancelSummary(seat),
                onDismissRequest = { show = false },
                onClosed = { finish() },
            ) {
                DialogButtons(
                    AppStrings.current.widgetSeatCancelAction,
                    {
                        // 退场动画期间再点不重复提交
                        if (show) {
                            show = false
                            sendBroadcast(
                                Intent(intent).setClass(this@SeatCancelActivity, LibraryActionReceiver::class.java).setFlags(0)
                                    .putExtra(LibraryActionReceiver.KEY_SEAT, seat?.takeIf { it.active }?.seat),
                            )
                        }
                    },
                    cancel = CommonStrings.current.cancel,
                    onCancel = { show = false },
                    danger = true,
                )
            }
        }
    }

    companion object {
        /** 这个框盖在桌面上，不算打开了 App（见 AppForeground）。 */
        @Volatile
        internal var showing = false
            private set

        /** [action] 是原本直接发给 [LibraryActionReceiver] 的那份意图。 */
        fun intent(context: Context, action: Intent): Intent =
            Intent(action).setClass(context, SeatCancelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/** 确认框正文：哪个座位；还没签到的，取消后 30 分钟内不能再约（和图书馆页的确认一致）。 */
internal fun seatCancelSummary(fact: LibrarySeatFact?): String {
    val seat = fact?.takeIf { it.active }
    val where = seat?.let { AppStrings.current.widgetSeatLabel(it.seat) + if (it.area.isBlank()) "" else "（${it.area}）" }
    val checkedIn = seat?.status == "使用中" || seat?.status == "暂离" // l10n-ignore
    return listOfNotNull(where, AppStrings.current.widgetSeatCooldownNote.takeUnless { checkedIn }).joinToString("\n")
}
