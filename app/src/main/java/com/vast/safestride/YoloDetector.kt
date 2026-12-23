package com.vast.safestride

import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * YOLOv8 (COCO, 80 classes) running on-device with TensorFlow Lite.
 * Expects the model exported by tools/export_model.py in app/src/main/assets.
 */
class YoloDetector(
    context: Context,
    modelFile: String = "yolov8n.tflite",
    private val confThreshold: Float = 0.35f,
    private val iouThreshold: Float = 0.45f
) {
    private val interpreter: Interpreter
    private val inputSize: Int
    private val outShape: IntArray
    private val inputBuffer: ByteBuffer
    private val pixels: IntArray
    private val output: Array<Array<FloatArray>>
    private var coordsInPixels = false
    private val channelsFirst: Boolean   // true if the model wants [1, 3, H, W] instead of [1, H, W, 3]

    init {
        val fd = context.assets.openFd(modelFile)
        val mapped = FileInputStream(fd.fileDescriptor).channel
            .map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        interpreter = Interpreter(mapped, Interpreter.Options().setNumThreads(4))

        val inShape = interpreter.getInputTensor(0).shape()
        channelsFirst = inShape[1] == 3                               // [1,3,H,W] vs [1,H,W,3]
        inputSize = if (channelsFirst) inShape[2] else inShape[1]
        outShape = interpreter.getOutputTensor(0).shape()             // [1, 84, N] or [1, N, 84]
        inputBuffer = ByteBuffer.allocateDirect(4 * inputSize * inputSize * 3).order(ByteOrder.nativeOrder())
        pixels = IntArray(inputSize * inputSize)
        output = Array(outShape[0]) { Array(outShape[1]) { FloatArray(outShape[2]) } }
    }

    fun detect(bitmap: Bitmap): List<Detection> {
        val scaled = Bitmap.createScaledBitmap(bitmap, inputSize, inputSize, true)
        scaled.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)
        inputBuffer.rewind()
        if (channelsFirst) {
            for (shift in intArrayOf(16, 8, 0)) {                     // R plane, then G, then B
                for (p in pixels) inputBuffer.putFloat(((p shr shift) and 0xFF) / 255f)
            }
        } else {
            for (p in pixels) {
                inputBuffer.putFloat(((p shr 16) and 0xFF) / 255f)
                inputBuffer.putFloat(((p shr 8) and 0xFF) / 255f)
                inputBuffer.putFloat((p and 0xFF) / 255f)
            }
        }
        if (scaled !== bitmap) scaled.recycle()

        interpreter.run(inputBuffer, output)
        return parse()
    }

    private fun parse(): List<Detection> {
        val transposed = outShape[1] > outShape[2]                    // [1, N, 84]
        val channels = if (transposed) outShape[2] else outShape[1]   // 84 = 4 box + 80 classes
        val anchors = if (transposed) outShape[1] else outShape[2]
        val o = output[0]
        fun v(ch: Int, i: Int) = if (transposed) o[i][ch] else o[ch][i]

        val candidates = ArrayList<Detection>()
        for (i in 0 until anchors) {
            var best = -1
            var bestScore = 0f
            for (c in 4 until channels) {
                val s = v(c, i)
                if (s > bestScore) { bestScore = s; best = c - 4 }
            }
            if (bestScore < confThreshold) continue

            val cx = v(0, i); val cy = v(1, i); val w = v(2, i); val h = v(3, i)
            if (cx > 1.5f || cy > 1.5f || w > 1.5f || h > 1.5f) coordsInPixels = true
            val k = if (coordsInPixels) inputSize.toFloat() else 1f

            candidates.add(
                Detection(
                    COCO_LABELS[best], bestScore,
                    ((cx - w / 2) / k).coerceIn(0f, 1f), ((cy - h / 2) / k).coerceIn(0f, 1f),
                    ((cx + w / 2) / k).coerceIn(0f, 1f), ((cy + h / 2) / k).coerceIn(0f, 1f)
                )
            )
        }
        return nms(candidates)
    }

    private fun nms(dets: List<Detection>): List<Detection> {
        val kept = ArrayList<Detection>()
        for (d in dets.sortedByDescending { it.confidence }) {
            if (kept.none { it.label == d.label && iou(it, d) > iouThreshold }) kept.add(d)
        }
        return kept
    }

    private fun iou(a: Detection, b: Detection): Float {
        val iw = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val ih = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        if (iw <= 0f || ih <= 0f) return 0f
        val inter = iw * ih
        return inter / (a.area + b.area - inter)
    }

    fun close() = interpreter.close()

    companion object {
        val COCO_LABELS get() = Labels.COCO
    }
}
