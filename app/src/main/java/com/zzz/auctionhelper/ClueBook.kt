package com.zzz.auctionhelper

import java.text.Normalizer
import java.text.NumberFormat
import java.util.Locale

data class ScanResult(
    val advice: Advice, val round: Int? = null, val cards: List<String> = emptyList(),
    val acquired: Set<Int> = emptySet(), val located: Boolean = true, val earlyPrice: Long? = null
)

enum class Initiator(val title: String) { NONE("未发起"), ME("我发起"), OTHER("他人发起") }

data class EarlyBid(val who: Initiator, val fee: Long, val before: Long?, val included: Boolean = false) {
    fun extra(cost: Long?): Long {
        if (who != Initiator.ME || included) return 0
        if (before != null && cost != null && cost >= before + fee) return 0
        return fee
    }
}

data class KnownClue(val text: String, val source: String)

/** 整局记录只在内存中。估值与投入是最新快照，绝不按回合相加。 */
class ClueBook {
    private val entries = mutableListOf<KnownClue>()
    val known: List<KnownClue> get() = entries
    private val seen = mutableSetOf<String>()
    var round: Int? = null
        private set
    var finalAuction = false
        private set
    var earlyPrice: Long? = null
        private set
    var early = EarlyBid(Initiator.NONE, 0, null)
    private var lastCost: Long? = null
    var notice = ""
        private set
    private val formatter = NumberFormat.getIntegerInstance(Locale.US)

    fun clear() {
        entries.clear()
        seen.clear()
        round = null
        finalAuction = false
        lastCost = null
        earlyPrice = null
        early = EarlyBid(Initiator.NONE, 0, null)
        notice = ""
    }

    private fun key(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC)
        .replace(Regex("""[\s,。.]$|[\s,]"""), "").uppercase(Locale.ROOT)

    fun save(text: String, index: Int? = null): Boolean {
        val clean = text.trim()
        if (clean.isEmpty() || entries.indices.any { it != index && key(entries[it].text) == key(clean) }) return false
        notice = ""
        val updated = KnownClue(clean, if (index == null) "手录" else "已校正")
        if (index == null) entries += updated else entries[index] = updated
        return true
    }

    fun delete(index: Int) {
        entries.removeAt(index)
        notice = ""
    }

    fun ingest(scan: ScanResult) {
        if (!scan.located) return
        val cost = scan.advice.cost
        val restart = (!scan.advice.finalAuction && (finalAuction && scan.round != null ||
            (scan.round ?: 5) < (round ?: 0))) || (scan.round == 1 && cost == 0L && (lastCost ?: 0L) > 0L)
        if (restart) clear()
        notice = if (restart) "已识别新局，记录已重置" else ""
        round = scan.round ?: round
        finalAuction = scan.advice.finalAuction
        earlyPrice = scan.earlyPrice
        if (cost != null) {
            lastCost = cost
            if (early.who == Initiator.ME && early.extra(cost) == 0L) early = early.copy(included = true)
        }
        val source = scan.round?.let { "第${it}回合" } ?: "已购"
        for (slot in scan.acquired) {
            val raw = scan.cards.getOrNull(slot).orEmpty().trim()
            if (raw.isBlank() || '?' in raw || '？' in raw) {
                notice = "已购卡未读清，请手录"
                continue
            }
            val fingerprint = key(raw)
            if (!seen.add(fingerprint) || entries.any { key(it.text) == fingerprint }) continue
            entries += KnownClue(raw, source)
            notice = listOf(notice, "已收录 $raw").filter { it.isNotBlank() }.joinToString(" · ")
        }
    }

    fun earlySummary(cost: Long?): String = when (early.who) {
        Initiator.OTHER -> "他人发起提前竞拍 · 你不付费"
        Initiator.ME -> "你已发起 · ${formatter.format(early.fee)}" +
            if (early.extra(cost) > 0) " 待计入，已另扣" else " 已含在屏显投入"
        Initiator.NONE -> when {
            finalAuction -> ""
            earlyPrice != null && (round ?: 0) >= 2 -> "抢拍费 ${formatter.format(earlyPrice)} · 点记录试算"
            else -> "第2回合共享后可提前竞拍"
        }
    }

    private enum class Kind { CELL_PRICE, CELL_COUNT, UNIT_PRICE, UNIT_COUNT, TOTAL }
    private data class Fact(val scope: String, val kind: Kind, val number: String)

    // 可识别的范围必须完整匹配，避免把「所有占格恰好为6格的藏品」当成全箱。
    private fun fact(text: String): Fact? {
        val raw = key(text).trimEnd('。', '.')
        val match = Regex("""(平均单件价值|平均每件价值|单件均价|平均价值|每格均价|每格平均价值|每单格平均价值|单格均价|单格平均价值|平均每格价值|平均单格价值|平均每个格子的价值|平均每个格子价值|总占格数|总占格|占格总数|总数量|总件数|件数|数量|总价值|总价)(?:为|是|:|=)?([0-9]+(?:\.[0-9]{1,2})?)(?:格|件|枚)?$""").find(raw) ?: return null
        val range = raw.take(match.range.first).trimEnd('其','的').removePrefix("所有").removePrefix("全部").trimEnd('的')
        val scope = when {
            range in setOf("全箱", "整箱", "藏品", "全箱藏品", "整箱藏品") -> "全箱"
            else -> {
                val group = range.removeSuffix("藏品").removeSuffix("的")
                    .replace(Regex("占格恰好为([0-9]+)格"), "$1格")
                if (!Regex("""(?:[CSABZ]级|\d{1,3}格|[一-龥]{2,10}类)""").matches(group)) return null
                group
            }
        }
        val metric = match.groupValues[1]
        val number = match.groupValues[2]
        val kind = when {
            "占格" in metric -> Kind.CELL_COUNT
            "数量" in metric || "件数" in metric -> Kind.UNIT_COUNT
            "格" in metric -> Kind.CELL_PRICE
            "总价" in metric -> Kind.TOTAL
            else -> Kind.UNIT_PRICE
        }
        if (kind in listOf(Kind.CELL_COUNT, Kind.UNIT_COUNT) && (number.toIntOrNull() ?: -1) !in 0..120) return null
        return Fact(scope, kind, number)
    }

    /** 同组两条线索才联算，跨组结果永不相加，不替换游戏显示值。 */
    fun deductions(): List<String> {
        val output = mutableListOf<String>()
        val groups = entries.mapNotNull { fact(it.text) }.groupBy { it.scope }
        for ((scope, facts) in groups) {
            val data = facts.groupBy { it.kind }
            if (data.values.any { set -> set.distinctBy { it.number }.size > 1 }) {
                output += "$scope 数值冲突，请校正"
                continue
            }
            fun read(kind: Kind) = data[kind]?.firstOrNull()?.number
            val totals = mutableSetOf<Long>()
            read(Kind.TOTAL)?.toLongOrNull()?.let { totals.add(it) }
            for ((priceKey, countKey) in listOf(Kind.CELL_PRICE to Kind.CELL_COUNT, Kind.UNIT_PRICE to Kind.UNIT_COUNT)) {
                val price = read(priceKey) ?: continue
                val count = read(countKey)
                if (count != null) AuctionRules.averageTotal(price, count)?.let { totals.add(it) }
                else if (totals.isEmpty()) output += "$scope 均价 $price · 缺同组" +
                    if (countKey == Kind.CELL_COUNT) "总占格" else "件数"
            }
            if (totals.size > 1) output += "$scope 总价不一致，请核对"
            else if (totals.size == 1) {
                val tag = if (scope == "全箱") "全箱试算" else "$scope 分项"
                output.add(0, "$tag ≈ ${formatter.format(totals.first())} · 不叠加")
            }
        }
        return output
    }
}
