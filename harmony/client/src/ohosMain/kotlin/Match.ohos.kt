package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.platform.decodeImage
import com.xjtu.toolbox.platform.decodeImageSize
import com.xjtu.toolbox.qrlogin.QrFrameDecoder
import com.xjtu.toolbox.social.MatchHost
import com.xjtu.toolbox.social.MatchScanOutcome
import com.xjtu.toolbox.social.matchImageScanOutcome
import com.xjtu.toolbox.social.toMatchIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class HarmonyMatchHost(
    private val schedule: PhoneScheduleHost,
    private val card: PhoneCard,
    private val profile: () -> HelloProfile?,
) : MatchHost {
    private val ownsSession = schedule.captureSession()

    override val friendTimetables = schedule.friendTimetables

    override fun cache(accountId: String?) = schedule.cache(accountId)

    override fun identity() = if (ownsSession()) profile()?.toMatchIdentity() else null

    override fun transactions() =
        card.homeSnapshot(schedule.accountId)?.transactions.orEmpty()
}

internal suspend fun scanMatchImage(): MatchScanOutcome {
    val bytes = try {
        pickSystemPhotos(1).singleOrNull()
    } catch (_: HostError) {
        return matchImageScanOutcome(null)
    } ?: return MatchScanOutcome()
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
