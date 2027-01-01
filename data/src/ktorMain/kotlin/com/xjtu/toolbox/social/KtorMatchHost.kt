package com.xjtu.toolbox.social

import com.xjtu.toolbox.card.KtorCampusCard
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.qrlogin.QrFrameDecoder
import com.xjtu.toolbox.schedule.KtorScheduleHost
import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

internal class KtorMatchHost(
    private val schedule: KtorScheduleHost,
    private val card: KtorCampusCard,
    private val profile: () -> HelloProfile?,
) : MatchHost {
    private val ownsSession = schedule.captureSession()

    override val io: CoroutineDispatcher = Dispatchers.IO

    override fun cache(accountId: String?) = schedule.cache(accountId)

    override fun identity(): MatchIdentity? = if (ownsSession()) profile()?.let {
        MatchIdentity(
            name = it.name,
            sno = it.sno,
            grade = it.grade,
            professionName = it.professionName,
            departmentName = it.departmentName,
            academyName = it.academyName,
            campusName = it.campusName,
            className = it.className,
        )
    } else null

    override fun transactions() =
        if (ownsSession()) card.homeSnapshot(schedule.accountId)?.transactions.orEmpty() else emptyList()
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
        if (result == null) MatchScanOutcome(reason = DataStrings.current.ktorQrNotFoundInImage)
        else MatchScanOutcome(code = result)
    }
}
