package com.zzz.auctionhelper

import java.text.Normalizer
import java.text.NumberFormat
import java.util.Locale

data class Valuation(val minVal: Long, val maxVal: Long)
data class Advice(
    val status: String, val amounts: String, val bid: String, val clues: String,
    val value: Valuation?, val cost: Long?, val price: Long? = null, val finalAuction: Boolean = false,
    val step: Long? = null, val leading: Boolean = false
)

object AuctionRules {
    private val spaces = Regex("\\s+")
    private val separator = Regex("[-~～〜—–−至到]+")
    private val amount = Regex("""(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,4})?万?""")
    private val quality = Regex("[ASZ]级")

    private fun normalize(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC)
        .replace(spaces, "").replace("萬", "万")

    fun parseAmount(raw: String): Long? {
        if (!amount.matches(raw)) return null
        val digits = raw.replace(",", "").removeSuffix("万")
        if ('.' in digits && !raw.endsWith("万")) return null
        val value = digits.toBigDecimal().movePointRight(if (raw.endsWith("万")) 4 else 0)
        return value.toPlainString().substringBefore('.').toLongOrNull()?.takeIf { it <= Int.MAX_VALUE }
    }

    // OCR 可能将代币图标识别成单个非数字字符。严禁从混杂数字中拼接金额。
    private fun numericLine(text: String, label: String): String {
        val raw = normalize(text).removePrefix(label).trimStart(':', '¥', '￥')
        return raw.replaceFirst(Regex("""^[^0-9.,?~—–−-]{1,2}(?=\d)"""), "")
    }

    fun valuation(text: String): Valuation? {
        val raw = numericLine(text, "参考估值")
        val parts = raw.split(separator)
        if (parts.size != 2) return null
        val lower = parts[0]
        val upper = parts[1].trimStart('¥', '￥')
        val sharedUnit = upper.endsWith("万") && !lower.endsWith("万") &&
            lower.substringBefore('.').length <= 4 && ',' !in lower
        val minVal = parseAmount(if (sharedUnit) lower + "万" else lower) ?: return null
        val maxVal = parseAmount(upper) ?: return null
        if (minVal > maxVal || maxVal == 0L) return null
        return Valuation(minVal, maxVal)
    }

    fun cost(text: String) = parseAmount(numericLine(text, "本局投入"))

    fun parseStep(text: String): Long? {
        val plus = normalize(text)
        return if (plus.startsWith('+')) parseAmount(plus.drop(1))?.takeIf { it > 0 } else null
    }

    fun averageTotal(price: String, count: String): Long? {
        val unit = price.trim().replace(",", "").toBigDecimalOrNull() ?: return null
        val cells = count.trim().toIntOrNull() ?: return null
        if (unit.signum() <= 0 || unit.scale() !in 0..2 || unit > Int.MAX_VALUE.toBigDecimal() || cells !in 1..120) return null
        return (unit * cells.toBigDecimal()).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
    }

    private fun isUnit(clue: String) = listOf("单格", "均价", "平均占格", "每格", "平均每个格", "每个格子").any { it in clue }

    fun clueTip(raw: String): String {
        val text = normalize(raw)
        return when {
            "占格恰好" in text || "平均单件" in text || "平均价值" in text -> "配同组件数，勿当全箱"
            isUnit(text) -> "核对范围，均价乘对应实际占格"
            "总价" in text -> "按范围核算，避免重复相加"
            "完整信息" in text -> "核对件数和费用"
            "品质" in text && ("轮廓" in text || "品类" in text) -> "结合已有线索定位单品"
            "占格" in text -> "配同品质均价"
            else -> ""
        }
    }

    fun grade(text: String): String {
        val clue = normalize(text).uppercase(Locale.ROOT)
        return when {
            isUnit(clue) || listOf("平均单件价值", "平均价值", "总价值", "总价", "完整信息").any { it in clue } -> "【T0优先】"
            ("品质" in clue && ("轮廓" in clue || "品类" in clue)) || "全部藏品的品质" in clue || quality.containsMatchIn(clue) || "最高价值" in clue || "最多占格" in clue -> "【T1推荐】"
            "轮廓" in clue || "品类" in clue -> "【T2跳过】"
            else -> "【未分级】"
        }
    }

    fun advise(board: BoardResult, value: Valuation?, cost: Long?, cards: List<String>): Advice {
        val format = NumberFormat.getIntegerInstance(Locale.US)
        fun number(n: Long) = format.format(n)
        val status = when {
            board.coloredCells == 0 && value == null -> "等待翻牌或点击识盘"
            board.purpleWarning -> board.summary + "\n⚠️紫货偏多，注意潜在高价小紫，核对≤4格工业品"
            else -> board.summary
        }
        val range = value?.let { "${number(it.minVal)}–${number(it.maxVal)}" } ?: "未读到"
        val amounts = "参考估值 $range  |  本局投入 ${cost?.let(::number) ?: "未读到"}"
        val bid = if (value == null && board.coloredCells == 0) "" else bidText(value, cost)
        val clues = buildString {
            cards.forEachIndexed { index, raw ->
                val card = normalize(raw)
                if (card.isNotEmpty()) appendLine("${index + 1} ${grade(card)}$card ${clueTip(card)}")
            }
            if (isEmpty()) append("线索未读到")
            if (cards.any { isUnit(normalize(it)) && "恰好" !in it }) {
                append("核对全箱格数和抢拍费后，可考虑提前竞拍打信息差")
            }
        }.trimEnd()
        return Advice(status, amounts, bid, clues, value, cost)
    }

    fun bidText(value: Valuation?, cost: Long?, fee: Long = 0, price: Long? = null, proposed: Boolean = false,
                step: Long? = null, leading: Boolean = false): String {
        if (value == null || cost == null) return "估值或投入未读全，可点校正"
        val f = NumberFormat.getIntegerInstance(Locale.US)
        val line = value.minVal - cost - fee
        val cap = maxOf(0L, line * 9 / 10)
        return buildString {
            append("建议最高出价: ${f.format(cap)}")
            if (cap == 0L) append("（停手）")
            append("\n参考保本线: ${f.format(line)} · 已扣场费")
            if (price != null) {
                append(if (proposed) "\n拟出价 " else "\n当前最高 ")
                append(f.format(price))
                append(when {
                    leading -> " · 已领先，勿加价"
                    price > cap -> " · 超限停手"
                    proposed -> " · 下限净余 ${f.format(line - price)}"
                    price == cap -> " · 不再加价"
                    else -> " · 加价空间 ${f.format(cap - price)}"
                })
            }
            if (price != null && step != null && !proposed) {
                val next = price + step
                append("\n下一口 ${f.format(next)}" + if (next > cap) " · 超限停手" else " · 核对余额")
            }
            append("\n仅他人溢价成交时，你分超额的25%")
        }
    }
}
