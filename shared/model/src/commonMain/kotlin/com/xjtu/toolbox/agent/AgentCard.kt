package com.xjtu.toolbox.agent

import com.xjtu.toolbox.card.CardInfo
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.util.formatHalfUp

private const val CARD_DETAIL_ROWS = 60
private val timestamp = Regex("""[0-9]{4}-[0-9]{2}-[0-9]{2}(?:[ T][0-9]{2}:[0-9]{2}(?::[0-9]{2})?)?""")
private val privateField = Regex("""(?i)https?://|[?&]\w+=|[0-9]{6,}|token|signature|付款码|支付码|二维码|签名|\p{Cc}""")

/** 工具只暴露展示所需字段。卡面标识、原始流水摘要和服务端错误不进入卡片、缓存或模型。 */
fun agentCardWidget(info: CardInfo, rows: List<Transaction>?, days: Int?): CardWidget {
    val identifiers = listOf(info.account, info.name, info.studentNo).filter(String::isNotBlank)
    fun label(value: String): String = value.trim().takeIf {
        it.length <= 80 && !privateField.containsMatchIn(it) && identifiers.none { id -> it.contains(id) }
    }.orEmpty()
    val transactions = rows.orEmpty().map { row ->
        Transaction(
            time = row.time.takeIf(timestamp::matches).orEmpty(),
            merchant = label(row.merchant).ifBlank { "未知商户" },
            amount = row.amount, balance = row.balance,
        )
    }
    return CardWidget(
        CardInfo(balance = info.balance, pendingAmount = info.pendingAmount, lostFlag = info.lostFlag,
            frozenFlag = info.frozenFlag, cardType = label(info.cardType)),
        transactions, days?.let { "最近${it}天" }.orEmpty(), rows != null,
        spend = transactions.filter { it.amount < 0 }.sumOf { -it.amount },
        income = transactions.filter { it.amount > 0 }.sumOf { it.amount },
    )
}

private fun money(value: Double) = formatHalfUp(value, 2)

/** [flowProblem]：流水没取到的原因；带着私密内容的不写。 */
fun agentCardText(card: CardWidget, days: Int?, detail: Boolean, flowProblem: String? = null): String = buildString {
    val info = card.info
    append("校园卡余额：¥${money(info.balance)}")
    if (info.pendingAmount > 0) append("，待入账¥${money(info.pendingAmount)}")
    if (info.lostFlag) append("（已挂失）")
    if (info.frozenFlag) append("（已冻结）")
    if (days == null) return@buildString
    if (!card.transactionsLoaded) {
        append("\n" + ToolReply.failed("transactions_${days}d", flowProblem?.takeUnless(privateField::containsMatchIn) ?: "unavailable"))
        return@buildString
    }
    val txs = card.transactions
    if (txs.isEmpty()) {
        append("\n最近${days}天无消费记录。")
        return@buildString
    }
    append("\n最近${days}天流水（共${txs.size}笔，支出¥${money(checkNotNull(card.spend))}，充值/收入¥${money(checkNotNull(card.income))}）\n")
    val full = detail || txs.size <= CARD_DETAIL_ROWS
    if (!full) {
        val out = txs.filter { it.amount < 0 }
        append("按商户支出（前 15）：\n")
        out.groupBy { it.displayMerchant }
            .map { (m, l) -> Triple(m, l.size, l.sumOf { -it.amount }) }
            .sortedByDescending { it.third }.take(15)
            .forEach { (m, n, sum) -> append("• $m｜$n 笔｜¥${money(sum)}\n") }
        append(if (days > 31) "按月支出：\n" else "按天支出：\n")
        out.groupBy { it.time.take(if (days > 31) 7 else 10) }
            .entries.sortedByDescending { it.key }
            .forEach { (k, l) -> append("• $k｜${l.size} 笔｜¥${money(l.sumOf { -it.amount })}\n") }
        append("明细（shown: $CARD_DETAIL_ROWS/${txs.size}）：\n")
    } else append("明细：\n")
    txs.take(if (full) txs.size else CARD_DETAIL_ROWS).forEach { t ->
        val amount = money(t.amount)
        append("${t.time}｜${t.displayMerchant}｜${if (amount.startsWith('-')) amount else "+$amount"}｜余额 ${money(t.balance)}\n")
    }
}.trimEnd()
