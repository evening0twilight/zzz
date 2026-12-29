package com.zzz.auctionhelper

import android.content.Context
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONArray
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** PP-OCRv4 line recognizer and the character table embedded in the PC model. */
internal class PcLineReader(context: Context) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        options.setInterOpNumThreads(1)
        val model = context.assets.open("ch_PP-OCRv4_rec_infer.onnx").use { it.readBytes() }
        env.createSession(model, options)
    }
    private val chars = listOf("") + session.metadata.customMetadata.getValue("character").split('\n') + " "
    private val row = FloatArray(chars.size)

    fun read(data: ByteArray, width: Int): String {
        val tensor = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        OnnxTensor.createTensor(env, tensor, longArrayOf(1, 3, 48, width.toLong())).use { input ->
            session.run(mapOf("x" to input)).use { output ->
                val prediction = output[0] as OnnxTensor
                check(prediction.info.shape.last() == chars.size.toLong())
                val scores = prediction.floatBuffer
                val line = StringBuilder()
                var previous = -1
                var sum = 0.0
                var count = 0
                while (scores.hasRemaining()) {
                    var best = -1f
                    var index = 0
                    scores.get(row)
                    for (i in row.indices) {
                        val p = row[i]
                        if (p > best) { best = p; index = i }
                    }
                    if (index != 0 && previous != index) {
                        line.append(chars[index])
                        sum += best
                        count++
                    }
                    previous = index
                }
                return JSONArray().put(line.toString()).put(sum / count.coerceAtLeast(1)).toString()
            }
        }
    }

    override fun close() = session.close()
}
