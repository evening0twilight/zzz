package com.zzz.auctionhelper

import android.content.Context
import android.graphics.Bitmap
import androidx.annotation.Keep
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer

/** One serialized worker owns Python, OCR, and the cross-frame PC match session. */
class AuctionScanner(private val context: Context) : AutoCloseable {
    private val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    private val pc = lazy { PcLineReader(context.applicationContext) }

    @Keep
    fun readLine(data: ByteArray, width: Int): String = pc.value.read(data, width)

    private val advisor = lazy {
        synchronized(Python::class.java) {
            if (!Python.isStarted()) Python.start(AndroidPlatform(context.applicationContext))
        }
        Python.getInstance().getModule("mobile_advisor")
            .callAttr("Advisor", context.noBackupFilesDir.resolve("matches").path, this)
    }

    fun scan(data: ByteArray, width: Int, height: Int, stride: Int, config: String): JSONObject =
        JSONObject(advisor.value.callAttr("scan", data, width, height, stride, config).toString())

    // Never run a fake frame through the PC match pipeline. ML Kit can initialize
    // on its own executor while we load the catalog, Python and ONNX on ours.
    fun warmUp() {
        val blank = Bitmap.createBitmap(96, 48, Bitmap.Config.ARGB_8888)
        recognizer.process(InputImage.fromBitmap(blank, 0)).addOnCompleteListener { blank.recycle() }
        advisor.value
        pc.value.read(ByteArray(3 * 48 * 320 * 4), 320)
    }

    fun selfTest(): String {
        val result = scan(ByteArray(1280 * 720 * 4), 1280, 720, 5120, """{"strategy":"1207"}""")
        check(result.has("head"))
        return advisor.value.callAttr("self_test").toString()
    }

    fun reset() {
        if (advisor.isInitialized()) advisor.value.callAttr("reset")
    }

    // Called from Python for each uncached crop requested by VisionAnalyzer.
    @Keep
    fun recognize(rgba: ByteArray, width: Int, height: Int): String {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
        val scaled = Bitmap.createScaledBitmap(bitmap, width * 2, height * 2, true)
        try {
            val result = Tasks.await(recognizer.process(InputImage.fromBitmap(scaled, 0)))
            val lines = JSONArray()
            for (line in result.textBlocks.flatMap { it.lines }
                .sortedWith(compareBy({ (it.boundingBox?.centerY() ?: 0) / 14 }, { it.boundingBox?.left }))) {
                val corners = line.cornerPoints ?: continue
                if (corners.size != 4) continue
                val box = JSONArray()
                for (point in corners) box.put(JSONArray().put(point.x / 2.0).put(point.y / 2.0))
                lines.put(JSONArray().put(box).put(line.text).put(line.confidence.toDouble()))
            }
            return lines.toString()
        } finally {
            scaled.recycle()
            bitmap.recycle()
        }
    }

    override fun close() {
        try {
            if (advisor.isInitialized()) advisor.value.callAttr("close")
        } finally {
            recognizer.close()
            if (pc.isInitialized()) pc.value.close()
        }
    }
}
