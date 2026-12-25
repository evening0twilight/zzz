package com.zzz.auctionhelper

import android.graphics.Bitmap
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlin.math.roundToInt

/** 仅在识盘工作线程上使用。所有识别请求共用同一帧，互不依赖。 */
class AuctionScanner : AutoCloseable {
    private val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())

    fun scan(frame: Bitmap): ScanResult {
        val w = frame.width
        val h = frame.height
        val pixels = IntArray(w * h)
        frame.getPixels(pixels, 0, w, 0, 0, w, h)
        fun pixel(x: Int, y: Int) = pixels[y * w + x]
        val layout = ScanLayout.locate(w, h, ::pixel)
            ?: return ScanResult(Advice("请在横屏拍卖界面识盘", "未定位到棋盘，可手动校正", "", "", null, null), located = false)
        val board = BoardAnalyzer.analyze(w, h, layout.board, ::pixel)
        val crops = mutableListOf<Bitmap>()
        try {
            crops += crop(frame, layout.valuation)
            crops += crop(frame, layout.cost)
            crops += crop(frame, if (layout.finalAuction) layout.price else layout.clues)
            if (!layout.finalAuction) {
                crops += crop(frame, layout.roundLabel)
                crops += crop(frame, layout.earlyCost)
            } else {
                crops += crop(frame, layout.bidStep)
                crops += crop(frame, layout.leadButton)
            }
            val tasks = crops.map { bitmap ->
                try {
                    recognizer.process(InputImage.fromBitmap(bitmap, 0))
                } catch (e: Exception) {
                    Tasks.forException<Text>(e)
                }
            }
            val results = tasks.mapIndexed { index, task ->
                try {
                    Tasks.await(task)
                } catch (e: Exception) {
                    Log.w("AuctionScanner", "区域 ${index + 1} 识别失败", e)
                    null
                }
            }
            val cards = if (layout.finalAuction) emptyList() else cardTexts(results[2], crops[2].height)
            val acquired = layout.acquiredSlots(w, h, ::pixel)
            val round = if (layout.finalAuction) null else results.getOrNull(3)?.text?.let { raw ->
                Regex("([1234])回[合台]").find(raw.replace(" ", ""))?.groupValues?.get(1)?.toIntOrNull()
            }
            val computed = AuctionRules.advise(
                board,
                AuctionRules.valuation(results[0]?.text.orEmpty()),
                AuctionRules.cost(results[1]?.text.orEmpty()),
                cards.mapIndexed { index, line -> if (index in acquired) "" else line }
            ).let { advice ->
                if (!layout.finalAuction) advice else advice.copy(
                    price = AuctionRules.cost(results[2]?.text.orEmpty()),
                    finalAuction = true,
                    step = AuctionRules.parseStep(results[3]?.text.orEmpty()),
                    leading = "领先" in results[4]?.text.orEmpty(),
                    clues = "最终拍卖 · 核对最低加价、剩余次数和余额，已领先时无需再加价。"
                )
            }
            val early = if (layout.finalAuction) null else AuctionRules.cost(results.getOrNull(4)?.text.orEmpty())?.takeIf { it > 0 }
            return ScanResult(computed, round, cards, acquired, earlyPrice = early)
        } finally {
            crops.forEach { it.recycle() }
        }
    }

    private fun crop(frame: Bitmap, region: Region): Bitmap {
        val (x1, y1, x2, y2) = region
        val x = (frame.width * x1).roundToInt()
        val y = (frame.height * y1).roundToInt()
        val w = (frame.width * x2).roundToInt().coerceAtMost(frame.width) - x
        val h = (frame.height * y2).roundToInt() - y
        val part = Bitmap.createBitmap(frame, x, y, w, h)
        // 放大小字，尤其是高度不足 32 像素的金额条。
        val scale = maxOf(1.0, 480.0 / w, 48.0 / h)
        if (scale == 1.0) return part
        val scaled = Bitmap.createScaledBitmap(part, (w * scale).roundToInt(), (h * scale).roundToInt(), true)
        if (scaled !== part) part.recycle()
        return scaled
    }

    private fun cardTexts(text: Text?, height: Int): List<String> {
        val cards = List(3) { StringBuilder() }
        val lines = text?.textBlocks.orEmpty().flatMap { it.lines }
            .sortedWith(compareBy({ it.boundingBox?.top }, { it.boundingBox?.left }))
        for (line in lines) {
            val y = line.boundingBox?.centerY() ?: continue
            if ((y * 3) % height < height * .6) {
                cards[(y * 3 / height).coerceIn(0, 2)].append(line.text)
            }
        }
        val raw = text?.text.orEmpty()
        if ("出价" in raw || "加价" in raw) return emptyList()
        return cards.map { it.toString().takeIf { line -> line.any { c -> c in '一'..'龥' } }.orEmpty() }
    }

    override fun close() = recognizer.close()
}
