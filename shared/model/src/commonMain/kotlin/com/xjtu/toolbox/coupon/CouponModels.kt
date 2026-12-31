package com.xjtu.toolbox.coupon

import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.campusEpochMsOf
import com.xjtu.toolbox.util.safeLong
import com.xjtu.toolbox.util.obj
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.JsonObject
import com.xjtu.toolbox.util.safeGet
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeString

private const val COUPON_BASE_URL = "https://egc.xjtu.edu.cn"

enum class CouponFilter(
    val label: String,
    val status: String,
    val count: String,
    val expired: String,
    val emptyTitle: String
) {
    AVAILABLE("可领取", "0", "", "3", "暂无可领取加餐券"),
    USABLE("可使用", "1", "1", "3", "暂无可使用加餐券"),
    USED_UP("已用完", "", "0", "", "暂无已用完加餐券"),
    EXPIRED("已过期", "", "1", "2", "暂无已过期加餐券")
}

@kotlinx.serialization.Serializable
data class CouponRecord(
    val sendId: String,
    val showCardId: String,
    val voucherName: String,
    val typeName: String,
    val amountFen: Long,
    val leftAmountFen: Long,
    val leftCount: Int,
    val startDate: String,
    val endDate: String,
    val imageUrl: String
) {
    val amountYuan: Double get() = amountFen / 100.0
    val leftAmountYuan: Double get() = leftAmountFen / 100.0

    /**
     * 有效期的最后一刻（epoch 毫秒）；学校只给日期时算到那天 23:59，认不出来是 null。
     * 没领的券也以它为领取截止：学校没有另给领取期限。
     */
    val expiresAt: Long?
        get() {
            val text = endDate.trim()
            val date = runCatching { LocalDate.parse(text.take(10)) }.getOrNull() ?: return null
            val time = runCatching { LocalTime.parse(text.drop(11).take(5)) }.getOrNull() ?: LocalTime(23, 59)
            return campusEpochMsOf(LocalDateTime(date, time))
        }
}

/** 还没过期的券里最早到期的时刻；都没写有效期时是 null。 */
fun List<CouponRecord>.earliestExpiry(now: Long): Long? = mapNotNull { it.expiresAt }.filter { it > now }.minOrNull()

/** 按到期时刻分开数张数，早到期的在前；认不出有效期的归到 0，排在最后。 */
fun List<CouponRecord>.countByExpiry(now: Long): List<Pair<Long, Int>> =
    groupingBy { coupon -> coupon.expiresAt?.takeIf { it > now } ?: 0L }.eachCount().toList()
        .sortedBy { (at, _) -> if (at == 0L) Long.MAX_VALUE else at }

data class CouponPage(
    val records: List<CouponRecord>,
    val total: Int
)

data class CouponDetail(
    val showCardId: String,
    val voucherName: String,
    val title: String,
    val description: String,
    val amountFen: Long,
    val leftAmountFen: Long,
    val startDate: String,
    val endDate: String,
    val batchId: String,
    val imageUrl: String,
    val closedPacketImageUrl: String,
    val openPacketImageUrl: String
) {
    val amountYuan: Double get() = amountFen / 100.0
}

object CouponJsonParser {
    fun parsePage(root: JsonObject): CouponPage {
        val data = root.obj("data")
            ?: return CouponPage(emptyList(), 0)
        val total = data.safeGet("total").safeInt(0)
        val records = data.arr("records")
            ?.mapNotNull { (it as? JsonObject)?.let(::parseRecord) }
            .orEmpty()
        return CouponPage(records, total)
    }

    fun parseDetail(root: JsonObject, showCardId: String): CouponDetail {
        val data = root.obj("data")
            ?: return CouponDetail(
                showCardId = showCardId,
                voucherName = "加餐券",
                title = "",
                description = "",
                amountFen = 0L,
                leftAmountFen = 0L,
                startDate = "",
                endDate = "",
                batchId = "",
                imageUrl = "",
                closedPacketImageUrl = "",
                openPacketImageUrl = ""
            )
        return CouponDetail(
            showCardId = showCardId,
            voucherName = data.safeGet("voucherName").safeString("加餐券"),
            title = data.safeGet("destitle").safeString(),
            description = data.safeGet("describes").safeString(),
            amountFen = data.safeGet("tranamt").safeLong(),
            leftAmountFen = data.safeGet("ltranamt").safeLong(),
            startDate = data.safeGet("startDate").safeString(),
            endDate = data.safeGet("endDate").safeString(),
            batchId = data.safeGet("batchId").safeString(),
            imageUrl = normalizeImageUrl(data.safeGet("pic").safeString()),
            closedPacketImageUrl = normalizeImageUrl(data.safeGet("rclose").safeString()),
            openPacketImageUrl = normalizeImageUrl(data.safeGet("ropen").safeString())
        )
    }

    private fun parseRecord(obj: JsonObject): CouponRecord {
        val pic = obj.safeGet("pic").safeString()
        return CouponRecord(
            sendId = obj.safeGet("sendId").safeString(),
            showCardId = obj.safeGet("showCardId").safeString(),
            voucherName = obj.safeGet("voucherName").safeString("加餐券"),
            typeName = obj.safeGet("typeName").safeString("加餐券"),
            amountFen = obj.safeGet("tranamt").safeLong(),
            leftAmountFen = obj.safeGet("ltranamt").safeLong(),
            leftCount = obj.safeGet("lknumber").safeInt(0),
            startDate = obj.safeGet("startDate").safeString(),
            endDate = obj.safeGet("endDate").safeString(),
            imageUrl = normalizeImageUrl(pic)
        )
    }

    private fun normalizeImageUrl(pic: String): String {
        if (pic.isBlank()) return ""
        return when {
            pic.startsWith("http://") || pic.startsWith("https://") -> pic
            pic.startsWith("/") -> COUPON_BASE_URL + pic
            else -> "$COUPON_BASE_URL/$pic"
        }
    }
}
