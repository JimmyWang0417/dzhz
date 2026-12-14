package com.xjtu.toolbox.demo

import com.xjtu.toolbox.card.Transaction
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

internal const val DEMO_CARD_BALANCE_CENTS = 12_856

internal fun demoCardTransactions(today: LocalDate): List<Transaction> {
    var balanceCents = DEMO_CARD_BALANCE_CENTS
    return demoPurchases.map { purchase ->
        val date = today.minus(purchase.daysAgo, DateTimeUnit.DAY)
        Transaction(
            time = "$date ${purchase.time}",
            merchant = purchase.merchant,
            amount = purchase.amountCents / 100.0,
            balance = balanceCents / 100.0,
            type = purchase.type,
            description = purchase.description,
        ).also { balanceCents -= purchase.amountCents }
    }
}

private data class DemoPurchase(
    val daysAgo: Int,
    val time: String,
    val merchant: String,
    val amountCents: Int,
    val type: String,
    val description: String,
)

// 从新到旧。日期按相对天数保存，余额由演示余额倒推。
private val demoPurchases = listOf(
    DemoPurchase(0, "11:40:05", "味缘盖浇饭", -1200, "消费", "味缘盖浇饭-持卡人消费"),
    DemoPurchase(1, "17:35:51", "自选餐", -300, "消费", "自选餐-电子账户消费"),
    DemoPurchase(1, "17:06:09", "凉煲", -1600, "消费", "凉煲-电子账户消费"),
    DemoPurchase(1, "15:23:00", "东区浴室和风", -8, "消费", "东区浴室-和风-电子账户消费"),
    DemoPurchase(1, "15:21:00", "东区浴室和风", -8, "消费", "东区浴室-和风-电子账户消费"),
    DemoPurchase(1, "15:20:00", "东区浴室和风", -2, "消费", "东区浴室-和风-电子账户消费"),
    DemoPurchase(2, "17:27:42", "自选四组", -1896, "消费", "自选四组-持卡人消费"),
    DemoPurchase(2, "11:30:51", "削筋面", -1100, "消费", "削筋面-电子账户消费"),
    DemoPurchase(3, "12:11:50", "民族风味小吃", -1300, "消费", "民族风味小吃-电子账户消费"),
    DemoPurchase(4, "12:05:13", "湘菜组", -1400, "消费", "湘菜组-电子账户消费"),
    DemoPurchase(5, "11:44:54", "重庆鸡公煲", -1400, "消费", "重庆鸡公煲-电子账户消费"),
    DemoPurchase(6, "17:55:40", "快餐", -1400, "消费", "快餐-电子账户消费"),
    DemoPurchase(6, "17:53:12", "库迪咖啡", -579, "消费", "库迪咖啡-电子账户消费"),
    DemoPurchase(6, "11:49:20", "湘菜组", -1800, "消费", "湘菜组-持卡人消费"),
    DemoPurchase(7, "17:10:50", "江记旧迹", -1200, "二维码支付", "江记旧迹-扫码支付"),
    DemoPurchase(7, "17:06:23", "梧晓桐便利店", -1780, "二维码支付", "梧晓桐便利店-扫码支付"),
    DemoPurchase(7, "11:21:04", "五谷鱼粉组", -1200, "消费", "五谷鱼粉组-持卡人消费"),
    DemoPurchase(7, "09:22:00", "东区浴室和风", -6, "消费", "东区浴室-和风-电子账户消费"),
    DemoPurchase(7, "09:20:00", "东区浴室和风", -14, "消费", "东区浴室-和风-电子账户消费"),
    DemoPurchase(8, "18:11:27", "砂锅饺子", -1200, "消费", "砂锅饺子-电子账户消费"),
)
