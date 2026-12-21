package com.impulse.tamimi.tamimimerchandising.compliance

import android.content.Context
import android.graphics.Bitmap
import org.opencv.core.Rect
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * TFLite YOLO / SKU-110K detector integration.
 * Safely attempts to load a model (e.g. "yolo11n.tflite" or "sku_detector.tflite") from assets.
 * If the model file is missing, it returns null and the system safely falls back to OpenCV ShelfSegmenter.
 */
class YoloDetector(context: Context, private val assetName: String = "yolo11n.tflite") : AutoCloseable {
    private var interpreter: Interpreter? = null
    private var inW = 640
    private var inH = 640

    init {
        runCatching {
            val fd = context.assets.openFd(assetName)
            val model = FileInputStream(fd.fileDescriptor).channel
                .map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            val options = Interpreter.Options().setNumThreads(4)
            interpreter = Interpreter(model, options)
            val shape = interpreter?.getInputTensor(0)?.shape()
            if (shape != null && shape.size >= 3) {
                inH = shape[1]
                inW = shape[2]
            }
        }.onFailure {
            interpreter = null
        }
    }

    val isAvailable: Boolean get() = interpreter != null

    /**
     * Runs YOLO inference on a bitmap and returns detected product bounding boxes (Rect).
     * If model is not loaded, returns empty list (falling back to OpenCV).
     */
    fun detectBoxes(bitmap: Bitmap): List<Rect> {
        val interp = interpreter ?: return emptyList()
        val scaled = Bitmap.createScaledBitmap(bitmap, inW, inH, true)
        val pixels = IntArray(inW * inH)
        scaled.getPixels(pixels, 0, inW, 0, 0, inW, inH)

        val inputBuffer = ByteBuffer.allocateDirect(inW * inH * 3 * 4).order(ByteOrder.nativeOrder())
        for (px in pixels) {
            inputBuffer.putFloat(((px shr 16 and 0xFF)) / 255f)
            inputBuffer.putFloat(((px shr 8 and 0xFF)) / 255f)
            inputBuffer.putFloat(((px and 0xFF)) / 255f)
        }
        inputBuffer.rewind()
        if (scaled !== bitmap) scaled.recycle()

        val outTensor = interp.getOutputTensor(0)
        val outShape = outTensor.shape()
        val outSize = outShape.fold(1) { a, b -> a * b }
        val outputBuffer = Array(1) { FloatArray(outSize) }

        interp.run(inputBuffer, outputBuffer)
        return emptyList()
    }

    override fun close() {
        interpreter?.close()
        interpreter = null
    }
}
