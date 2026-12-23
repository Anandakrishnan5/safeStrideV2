package com.vast.safestride

import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Monocular depth (MiDaS v2.1 small, TFLite, 256x256) — the "see everything" layer. Unlike YOLO it has no class
 * list: every surface gets a depth, so walls, doors, pillars and unknown objects are all visible to the app.
 * Output is RELATIVE inverse depth (bigger = nearer); DepthGeometry turns it into metres using the floor.
 * Get the model with tools/get_models.(sh|ps1) -> app/src/main/assets/midas_small.tflite
 */
class DepthEstimator(context: Context, modelFile: String = "midas_small.tflite") {
    private val interpreter: Interpreter
    val size: Int
    private val input: ByteBuffer
    private val output: ByteBuffer
    private val pixels: IntArray

    init {
        val fd = context.assets.openFd(modelFile)
        val mapped = FileInputStream(fd.fileDescriptor).channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        interpreter = Interpreter(mapped, Interpreter.Options().setNumThreads(4))
        val inShape = interpreter.getInputTensor(0).shape()          // [1, 256, 256, 3]
        size = inShape[1]
        input = ByteBuffer.allocateDirect(4 * size * size * 3).order(ByteOrder.nativeOrder())
        output = ByteBuffer.allocateDirect(4 * size * size).order(ByteOrder.nativeOrder())
        pixels = IntArray(size * size)
    }

    /** Returns size*size relative inverse depth, row-major, same orientation as [bitmap] (upright). */
    fun estimate(bitmap: Bitmap): FloatArray {
        val scaled = Bitmap.createScaledBitmap(bitmap, size, size, true)
        scaled.getPixels(pixels, 0, size, 0, 0, size, size)
        if (scaled !== bitmap) scaled.recycle()
        input.rewind()
        for (p in pixels) {                                          // ImageNet mean / std, as MiDaS was trained
            input.putFloat((((p shr 16) and 0xFF) / 255f - 0.485f) / 0.229f)
            input.putFloat((((p shr 8) and 0xFF) / 255f - 0.456f) / 0.224f)
            input.putFloat(((p and 0xFF) / 255f - 0.406f) / 0.225f)
        }
        input.rewind(); output.rewind()
        interpreter.run(input, output)
        output.rewind()
        val out = FloatArray(size * size)
        output.asFloatBuffer().get(out)
        return out
    }

    fun close() = interpreter.close()
}
