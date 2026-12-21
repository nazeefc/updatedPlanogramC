package com.impulse.tamimi.tamimimerchandising.compliance

import android.content.Context
import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.opencv.android.Utils
import org.opencv.calib3d.Calib3d
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDMatch
import org.opencv.core.MatOfFloat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfKeyPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.features2d.DescriptorMatcher
import org.opencv.features2d.ORB
import org.opencv.imgproc.Imgproc
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.min
import kotlin.math.sqrt

/*
 * The four signals that say "this facing is that SKU". Each one alone fails on some packs
 * (store light, angle, look-alike flavours); SkuIdentifier combines them.
 */

// ---------------------------------------------------------------- 1. Visual embedding (TFLite)

interface ImageEmbedder : Closeable {
    /** L2-normalised feature vector; cosine similarity = dot product. */
    fun embed(bitmap: Bitmap): FloatArray
}

/**
 * Any image-embedding .tflite in assets (e.g. MobileNetV3 / EfficientNet-Lite feature vector, or your own
 * model that gives the "cosine similarity" today). Float32 or uint8 input, NHWC RGB.
 * mean/std: float input = (pixel - mean) / std. 127.5/127.5 gives [-1, 1]; 0/255 gives [0, 1].
 */
class TfliteEmbedder(
    context: Context,
    assetName: String,
    private val mean: Float = 127.5f,
    private val std: Float = 127.5f,
    threads: Int = 4,
) : ImageEmbedder {
    private val interpreter: Interpreter
    private val inW: Int
    private val inH: Int
    private val inType: DataType
    private val outLen: Int

    init {
        val fd = context.assets.openFd(assetName)
        val model = FileInputStream(fd.fileDescriptor).channel
            .map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        interpreter = Interpreter(model, Interpreter.Options().setNumThreads(threads))
        val shape = interpreter.getInputTensor(0).shape()   // [1, h, w, 3]
        inH = shape[1]; inW = shape[2]
        inType = interpreter.getInputTensor(0).dataType()
        outLen = interpreter.getOutputTensor(0).shape().fold(1) { a, b -> a * b }
    }

    override fun embed(bitmap: Bitmap): FloatArray {
        val img = Bitmap.createScaledBitmap(bitmap, inW, inH, true)
        val px = IntArray(inW * inH).also { img.getPixels(it, 0, inW, 0, 0, inW, inH) }
        val input: ByteBuffer = if (inType == DataType.UINT8) {
            ByteBuffer.allocateDirect(inW * inH * 3).order(ByteOrder.nativeOrder()).apply {
                px.forEach { put((it shr 16 and 0xFF).toByte()); put((it shr 8 and 0xFF).toByte()); put((it and 0xFF).toByte()) }
            }
        } else {
            ByteBuffer.allocateDirect(inW * inH * 3 * 4).order(ByteOrder.nativeOrder()).apply {
                px.forEach {
                    putFloat(((it shr 16 and 0xFF) - mean) / std)
                    putFloat(((it shr 8 and 0xFF) - mean) / std)
                    putFloat(((it and 0xFF) - mean) / std)
                }
            }
        }
        input.rewind()
        if (img !== bitmap) img.recycle()
        val outType = interpreter.getOutputTensor(0).dataType()
        val v = FloatArray(outLen)
        if (outType == DataType.FLOAT32) {
            val out = Array(1) { FloatArray(outLen) }
            interpreter.run(input, out)
            System.arraycopy(out[0], 0, v, 0, outLen)
        } else {   // quantised output: dequantise with the tensor's scale / zero point
            val out = ByteBuffer.allocateDirect(outLen).order(ByteOrder.nativeOrder())
            interpreter.run(input, out)
            out.rewind()
            val q = interpreter.getOutputTensor(0).quantizationParams()
            for (i in 0 until outLen) v[i] = ((out.get().toInt() and 0xFF) - q.zeroPoint) * q.scale
        }
        return l2(v)
    }

    override fun close() = interpreter.close()
}

fun l2(v: FloatArray): FloatArray {
    val n = sqrt(v.fold(0.0) { a, x -> a + x * x }).toFloat()
    if (n > 0) for (i in v.indices) v[i] /= n
    return v
}

fun cosine(a: FloatArray, b: FloatArray): Double {
    var s = 0.0
    for (i in a.indices) s += a[i] * b[i]
    return s
}

// ---------------------------------------------------------------- 2. OCR (ML Kit + Tesseract)

interface OcrEngine : Closeable {
    /** Blocking: call off the main thread. */
    fun read(bitmap: Bitmap): String
}

/** ML Kit on-device Latin text recognition (com.google.mlkit:text-recognition, bundled model = offline). */
class MlKitOcr : OcrEngine {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    override fun read(bitmap: Bitmap): String = Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0))).text
    override fun close() = recognizer.close()
}

/*
 * Tesseract (tesseract4android) used to sit here as a second OCR engine. It is out of the build:
 * it needs a ~15 MB tessdata/eng.traineddata shipped with the app, and ML Kit alone reads the
 * pack fronts well enough. To bring it back, add cz.adaptech.tesseract4android:tesseract4android,
 * put the traineddata on the device and implement OcrEngine over TessBaseAPI.
 */

/** Runs several engines and joins the text. One engine today; the shape is kept for a second one. */
class CombinedOcr(private vararg val engines: OcrEngine) : OcrEngine {
    override fun read(bitmap: Bitmap) = engines.joinToString(" ") { runCatching { it.read(bitmap) }.getOrDefault("") }
    override fun close() = engines.forEach { it.close() }
}

/** OCR needs text at least ~20 px high: small crops are enlarged first, with CLAHE contrast enhancement for blurry text. */
fun ocrReady(bitmap: Bitmap, minHeight: Int = 600): Bitmap {
    val resized = if (bitmap.height >= minHeight) bitmap
    else Bitmap.createScaledBitmap(bitmap, bitmap.width * minHeight / bitmap.height, minHeight, true)
    return runCatching {
        val mat = resized.toRgbaMat()
        val gray = Mat()
        Imgproc.cvtColor(mat, gray, Imgproc.COLOR_RGBA2GRAY)
        val clahe = Imgproc.createCLAHE(3.0, Size(8.0, 8.0))
        val enhancedGray = Mat()
        clahe.apply(gray, enhancedGray)
        val enhancedRgba = Mat()
        Imgproc.cvtColor(enhancedGray, enhancedRgba, Imgproc.COLOR_GRAY2RGBA)
        val out = enhancedRgba.toBitmap()
        mat.release(); gray.release(); enhancedGray.release(); enhancedRgba.release()
        out
    }.getOrDefault(resized)
}

// ---------------------------------------------------------------- 3. ORB artwork match (OpenCV)

class OrbMatcher(features: Int = 800) {
    class Desc(val keypoints: MatOfKeyPoint, val descriptors: Mat) {
        fun release() { keypoints.release(); descriptors.release() }
    }

    private val orb = ORB.create(features)
    private val matcher = DescriptorMatcher.create(DescriptorMatcher.BRUTEFORCE_HAMMING)
    private val clahe = Imgproc.createCLAHE(2.0, Size(4.0, 4.0))

    /** rgba: CV_8UC4 from Utils.bitmapToMat. Resized to height 256 so SKU images and facings compare at one scale. */
    @Synchronized
    fun describe(rgba: Mat): Desc {
        val gray = Mat()
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        val r = 256.0 / gray.rows()
        Imgproc.resize(gray, gray, Size(gray.cols() * r, 256.0), 0.0, 0.0, Imgproc.INTER_AREA)
        clahe.apply(gray, gray)
        val kp = MatOfKeyPoint()
        val d = Mat()
        orb.detectAndCompute(gray, Mat(), kp, d)
        gray.release()
        return Desc(kp, d)
    }

    /** Matches that survive Lowe's ratio test and a RANSAC homography. ~15+ is a strong artwork match. */
    @Synchronized
    fun inliers(a: Desc, b: Desc): Int {
        if (a.descriptors.rows() < 5 || b.descriptors.rows() < 5) return 0
        val knn = mutableListOf<MatOfDMatch>()
        matcher.knnMatch(a.descriptors, b.descriptors, knn, 2)
        val good = knn.mapNotNull { m ->
            val pair = m.toArray()
            if (pair.size == 2 && pair[0].distance < 0.8f * pair[1].distance) pair[0] else null
        }
        knn.forEach { it.release() }
        if (good.size < 6) return good.size
        val ka = a.keypoints.toArray()
        val kb = b.keypoints.toArray()
        val src = MatOfPoint2f(*good.map { ka[it.queryIdx].pt }.toTypedArray<Point>())
        val dst = MatOfPoint2f(*good.map { kb[it.trainIdx].pt }.toTypedArray<Point>())
        val mask = Mat()
        val h = Calib3d.findHomography(src, dst, Calib3d.RANSAC, 8.0, mask)
        val n = if (h.empty()) 0 else Core.countNonZero(mask)
        listOf(src, dst, mask, h).forEach { it.release() }
        return n
    }
}

// ---------------------------------------------------------------- 4. Colour (OpenCV)

object ColorHist {
    /** H x S histogram (18 x 8), normalised. Weak signal under store light: small weight only. */
    fun of(rgba: Mat): Mat {
        val rgb = Mat(); val hsv = Mat()
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
        Imgproc.cvtColor(rgb, hsv, Imgproc.COLOR_RGB2HSV)
        val hist = Mat()
        Imgproc.calcHist(listOf(hsv), MatOfInt(0, 1), Mat(), hist, MatOfInt(18, 8), MatOfFloat(0f, 180f, 0f, 256f))
        Core.normalize(hist, hist)
        rgb.release(); hsv.release()
        return hist
    }

    fun correl(a: Mat, b: Mat): Double = Imgproc.compareHist(a, b, Imgproc.HISTCMP_CORREL)
}

/**
 * An unclear facing is usually just small: a 200 px tall crop has too few ORB keypoints and the OCR
 * misreads print under ~20 px. Enlarge it (bicubic, up to [maxScale]x, to [targetHeight]) and apply an
 * unsharp mask so the edges the enlargement softened come back. Returns null when the crop is already
 * big enough, so the caller skips a pointless second pass.
 */
fun upscaleForRecognition(src: Bitmap, targetHeight: Int = 720, maxScale: Double = 3.0): Bitmap? {
    if (src.height <= 0 || src.height >= targetHeight) return null
    val scale = min(maxScale, targetHeight.toDouble() / src.height)
    if (scale < 1.2) return null
    val rgba = src.toRgbaMat()
    val big = Mat()
    Imgproc.resize(rgba, big, Size(), scale, scale, Imgproc.INTER_CUBIC)
    val blur = Mat()
    Imgproc.GaussianBlur(big, blur, Size(0.0, 0.0), 2.0)
    Core.addWeighted(big, 1.6, blur, -0.6, 0.0, big)
    val out = big.toBitmap()
    listOf(rgba, big, blur).forEach { it.release() }
    return out
}

fun Bitmap.toRgbaMat(): Mat = Mat().also { Utils.bitmapToMat(this, it) }

fun Mat.toBitmap(): Bitmap {
    val bmp = Bitmap.createBitmap(cols(), rows(), Bitmap.Config.ARGB_8888)
    val src = if (type() == CvType.CV_8UC4) this else Mat().also {
        Imgproc.cvtColor(this, it, if (channels() == 1) Imgproc.COLOR_GRAY2RGBA else Imgproc.COLOR_RGB2RGBA)
    }
    Utils.matToBitmap(src, bmp)
    if (src !== this) src.release()
    return bmp
}
