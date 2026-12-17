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
import kotlin.io.encoding.Base64

internal class HarmonyMatchHost(
    private val schedule: PhoneScheduleHost,
    private val card: PhoneCard,
    private val profile: () -> HelloProfile?,
) : MatchHost {
    private val ownsSession = schedule.captureSession()

    override fun cache(accountId: String?) = schedule.cache(accountId)

    override fun identity() = if (ownsSession()) profile()?.toMatchIdentity() else null

    override fun transactions() =
        card.homeSnapshot(schedule.accountId)?.transactions.orEmpty()
}

internal suspend fun scanMatchImage(): MatchScanOutcome {
    val selected = try {
        Host.call("pickImage", "")
    } catch (failure: HostError) {
        return if (failure.message.orEmpty().startsWith("已取消")) MatchScanOutcome()
        else matchImageScanOutcome(null)
    }
    if (selected.isEmpty()) return MatchScanOutcome()
    return withContext(Dispatchers.Default) {
        val bytes = runCatching { Base64.decode(selected) }.getOrNull()
        val size = bytes?.let(::decodeImageSize)
        val bitmap = if (bytes != null && size != null) decodeImage(bytes, size, 1600) else null
        val result = bitmap?.let {
            val pixels = IntArray(it.width * it.height)
            it.readPixels(pixels)
            QrFrameDecoder.decodeArgb(pixels, it.width, it.height)
        }
        matchImageScanOutcome(result)
    }
}
