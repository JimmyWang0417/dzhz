package com.xjtu.toolbox.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

class MobileLibrary(
    val seatRequests: LibraryFocus.Inbox,
    val source: LibrarySource,
    val onBookingChanged: (MyBookingInfo?, Boolean) -> Unit,
    val reAuthenticate: suspend () -> Unit,
    val scanner: @Composable (() -> Unit, (LibrarySeatQr) -> Unit) -> Unit,
    val onDeskBookingConfirmed: ((MyBookingInfo, Long) -> Unit)? = null,
    val scanWindow: @Composable (() -> Unit, @Composable () -> Unit) -> Unit = { dismiss, content ->
        Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false), content = content)
    },
    val initialTimer: LibraryBookingTimer? = null,
    val onTimerChanged: ((LibraryBookingTimer?) -> Unit)? = null,
)

/** The in-library scanner returns its seat to the already-open map. */
@Composable
fun MobileLibrary.MobileLibraryPage(onBack: () -> Unit) {
    val hints = remember { com.xjtu.toolbox.settings.CampusHints() }
    var seatHandler by remember(source) { mutableStateOf<((LibraryFocus.Target) -> Unit)?>(null) }
    LibraryScreen(
        seatRequests = seatRequests,
        source = source,
        onBack = onBack,
        onBookingChanged = onBookingChanged,
        onDeskBookingConfirmed = onDeskBookingConfirmed,
        initialTimer = initialTimer,
        onTimerChanged = onTimerChanged,
        reAuthenticate = reAuthenticate,
        showFirstUseHint = hints.showLibraryHint(),
        onFirstUseHintRead = hints::acknowledgeLibrary,
        onScan = { seatHandler = it },
    )
    seatHandler?.let { openSeat ->
        val dismiss = { seatHandler = null }
        scanWindow(dismiss) {
            scanner(dismiss) { qr ->
                dismiss()
                openSeat(qr.focusTarget())
            }
        }
    }
}
