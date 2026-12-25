package com.zzz.auctionhelper

import android.graphics.Bitmap
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlin.math.roundToInt

/** 仅在识盘工作线程上使用。三个识别请求共用同一帧，互不依赖。 */
class AuctionScanner : AutoCloseable {
    private val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())

    fun scan(frame: Bitmap): Advice {
        val board = BoardAnalyzer.analyze(frame.width, frame.height, frame::getPixel)
        val crops = mutableListOf<Bitmap>()
        try {
            crops += crop(frame, 0.28, 0.14, 0.48, 0.21)
            crops += crop(frame, 0.65, 0.14, 0.82, 0.21)
            crops += crop(frame, 0.65, 0.22, 0.86, 0.82)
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
            return AuctionRules.advise(
                board,
                AuctionRules.valuation(results[0]?.text.orEmpty()),
                AuctionRules.cost(results[1]?.text.orEmpty()),
                cardTexts(results[2], crops[2].height)
            )
        } finally {
            crops.forEach { it.recycle() }
        }
    }

    private fun crop(frame: Bitmap, x1: Double, y1: Double, x2: Double, y2: Double): Bitmap {
        val x = (frame.width * x1).roundToInt()
        val y = (frame.height * y1).roundToInt()
        val w = (frame.width * x2).roundToInt() - x
        val h = (frame.height * y2).roundToInt() - y
        val region = Bitmap.createBitmap(frame, x, y, w, h)
        // 放大小字，尤其是高度不足 32 像素的金额条。
        val scale = maxOf(1.0, 480.0 / w, 48.0 / h)
        if (scale == 1.0) return region
        val scaled = Bitmap.createScaledBitmap(region, (w * scale).roundToInt(), (h * scale).roundToInt(), true)
        if (scaled !== region) region.recycle()
        return scaled
    }

    private fun cardTexts(text: Text?, height: Int): List<String> {
        val cards = List(3) { StringBuilder() }
        val lines = text?.textBlocks.orEmpty().flatMap { it.lines }
            .sortedWith(compareBy({ it.boundingBox?.top }, { it.boundingBox?.left }))
        for (line in lines) {
            val y = line.boundingBox?.centerY() ?: continue
            cards[(y * 3 / height).coerceIn(0, 2)].append(line.text)
        }
        return cards.map { it.toString() }
    }

    override fun close() = recognizer.close()
}
