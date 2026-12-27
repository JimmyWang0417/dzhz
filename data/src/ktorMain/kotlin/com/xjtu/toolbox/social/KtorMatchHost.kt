package com.xjtu.toolbox.social

import com.xjtu.toolbox.card.KtorCampusCard
import com.xjtu.toolbox.hello.HelloProfile
import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import com.xjtu.toolbox.qrlogin.QrFrameDecoder
import com.xjtu.toolbox.schedule.KtorScheduleHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class KtorMatchHost(
    private val schedule: KtorScheduleHost,
    private val card: KtorCampusCard,
    private val profile: () -> HelloProfile?,
) : MatchHost {
    private val ownsSession = schedule.captureSession()

    override val friendTimetables = schedule.friendTimetables

    override fun cache(accountId: String?) = schedule.cache(accountId)

    override fun identity() = if (ownsSession()) profile()?.toMatchIdentity() else null

    override fun transactions() =
        card.homeSnapshot(schedule.accountId)?.transactions.orEmpty()
}

internal suspend fun scanMatchQrImage(pickImageBytes: suspend () -> ByteArray?): MatchScanOutcome {
    val bytes = pickImageBytes() ?: return MatchScanOutcome()
    return withContext(Dispatchers.Default) {
        val size = decodeImageSize(bytes)
        val bitmap = size?.let { decodeImage(bytes, it, 1600) }
        val result = bitmap?.let {
            val pixels = IntArray(it.width * it.height)
            it.readPixels(pixels)
            QrFrameDecoder.decodeArgb(pixels, it.width, it.height)
        }
        matchImageScanOutcome(result)
    }
}
