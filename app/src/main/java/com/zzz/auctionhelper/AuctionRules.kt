package com.zzz.auctionhelper

import java.text.Normalizer
import java.text.NumberFormat
import java.util.Locale

data class Valuation(val minVal: Long, val maxVal: Long)
data class Advice(val status: String, val amounts: String, val bid: String, val clues: String)

object AuctionRules {
    private val spaces = Regex("\\s+")
    private val separator = Regex("[-~～〜—–−至到]+")
    private val amount = Regex("""(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,4})?万?""")
    private val quality = Regex("[ASZ]级")

    private fun normalize(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC)
        .replace(spaces, "").replace("萬", "万")

    private fun parseAmount(raw: String): Long? {
        if (!amount.matches(raw)) return null
        val digits = raw.replace(",", "").removeSuffix("万")
        if ('.' in digits && !raw.endsWith("万")) return null
        val value = digits.toBigDecimal().movePointRight(if (raw.endsWith("万")) 4 else 0)
        return value.toPlainString().substringBefore('.').toLongOrNull()?.takeIf { it <= Int.MAX_VALUE }
    }

    fun valuation(text: String): Valuation? {
        val raw = normalize(text).removePrefix("参考估值").trimStart(':', '¥', '￥')
        val parts = raw.split(separator)
        if (parts.size != 2) return null
        val lower = parts[0]
        val upper = parts[1].trimStart('¥', '￥')
        val sharedUnit = upper.endsWith("万") && !lower.endsWith("万") &&
            lower.substringBefore('.').length <= 4 && ',' !in lower
        val minVal = parseAmount(if (sharedUnit) lower + "万" else lower) ?: return null
        val maxVal = parseAmount(upper) ?: return null
        if (minVal <= 0 || minVal > maxVal) return null
        return Valuation(minVal, maxVal)
    }

    fun cost(text: String) = parseAmount(normalize(text).removePrefix("本局投入").trimStart(':', '¥', '￥'))

    fun grade(text: String): String {
        val clue = normalize(text).uppercase(Locale.ROOT)
        return when {
            listOf("单格", "均价", "平均单件价值", "总价值", "完整信息").any { it in clue } -> "【T0必买/抢拍】"
            "品质和轮廓" in clue || "全部藏品的品质" in clue || quality.containsMatchIn(clue) -> "【T1推荐】"
            "轮廓" in clue || "品类" in clue -> "【T2跳过】"
            else -> "【未分级】"
        }
    }

    fun advise(board: BoardResult, value: Valuation?, cost: Long?, cards: List<String>): Advice {
        val format = NumberFormat.getIntegerInstance(Locale.US)
        fun number(n: Long) = format.format(n)
        val status = when {
            board.coloredCells == 0 && value == null -> "等待翻牌或点击识盘"
            board.purpleWarning -> board.summary + "\n⚠️紫货偏多，注意潜在高价小紫"
            else -> board.summary
        }
        val range = value?.let { "${number(it.minVal)}–${number(it.maxVal)}" } ?: "未读到"
        val amounts = "参考估值 $range  |  本局投入 ${cost?.let(::number) ?: "未读到"}"
        val bid = if (value == null || cost == null) {
            if (board.coloredCells == 0 && value == null) "" else "估值或投入未读全，请重新识盘"
        } else {
            val line = value.minVal - cost
            val limit = if (line > 0) number(line * 9 / 10) else "0（停手）"
            "保本线: ${number(line)} | 超价即停手吃25%返还\n建议最高出价: $limit"
        }
        val clues = buildString {
            cards.forEachIndexed { index, raw ->
                val card = normalize(raw)
                if (card.isNotEmpty()) appendLine("${index + 1} ${grade(card)}$card")
            }
            if (isEmpty()) append("线索未读到")
            if (cards.any { "单格" in normalize(it) || "均价" in normalize(it) }) {
                append("可考虑提前竞拍打信息差")
            }
        }.trimEnd()
        return Advice(status, amounts, bid, clues)
    }
}
