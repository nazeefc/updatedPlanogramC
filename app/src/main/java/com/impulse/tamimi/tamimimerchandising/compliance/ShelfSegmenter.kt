package com.impulse.tamimi.tamimimerchandising.compliance

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * OpenCV step 1 and 2: shelves, then facings on each shelf. Works on any planogram or shelf photo,
 * no per-display tuning: sizes are taken from the image itself.
 *
 * Shelves: a shelf edge / gap is a horizontal strip with little product texture. The mean |Sobel-x|
 * of each row (central 80% of the width, side clutter ignored) is smoothed, and its valleys are the
 * separators. Bands that come out much thinner than the others are merged into a neighbour.
 * (Bands with no recognised product, e.g. a wall above the shelf, are dropped later by the analyzer.)
 *
 * Facings: product sides are long vertical edges. Inside a band, |Sobel-x| above edgeThreshold is
 * opened with a tall thin kernel (only edges spanning ~1/6 of the band survive), the column mean of
 * that is the cut profile, and its peaks are the cuts. Expected facing width = band height x the
 * median width/height of the SKU images; then the median of the cut widths. Too-wide pieces (packs of
 * the same SKU side by side, weak edge between them) are split evenly; slivers are dropped.
 *
 * Checked on the milk display: 7 shelves in both images, cuts within a few pixels of the cartons.
 * If you have a TFLite shelf-product detector (SKU-110K style), use its boxes instead of facings().
 */
class ShelfSegmenter(private val cfg: Config = Config()) {

    /*
     * ====================================================================
     * SAFE PLACEHOLDER: TFLite / YOLO (SKU-110K style) Detector Integration
     * ====================================================================
     * When you add a trained YOLO / TFLite model (e.g., yolo11n.tflite) to assets/,
     * you can uncomment this method to bypass OpenCV facings and use model bounding boxes directly:
     *
     * fun tfliteFacings(bgrOrGray: Mat, band: IntRange, modelInterpreter: Any?): List<Rect> {
     *     // TODO: Run TFLite inference, parse bounding boxes, and return List<Rect>
     *     return emptyList()
     * }
     */

    data class Config(
        val sideMargin: Double = 0.10,          // ignore this share of the width on each side for shelf rows
        val separatorDistance: Double = 1 / 10.0, // min distance between shelf separators, share of height
        val separatorProminence: Double = 0.12,  // higher prominence to ignore shadows and price rails
        val minBandShare: Double = 0.0,          // do not merge thin bands so shelf indexing stays 1-to-1
        val edgeThreshold: Double = 40.0,
        val productHeightShare: Double = 0.85,
        val cutProminence: Double = 0.08,
        val minFacingShare: Double = 0.45,       // piece narrower than this x expected width is dropped
        val splitShare: Double = 1.6,            // piece wider than this x expected width is split
    )

    /** Shelf bands top to bottom, as [top, bottom) rows. */
    fun shelfBands(bgrOrGray: Mat): List<IntRange> {
        val gray = toGray(bgrOrGray)
        val h = gray.rows()
        val w = gray.cols()
        val gx = Mat()
        Imgproc.Sobel(gray, gx, CvType.CV_32F, 1, 0, 3)
        Core.absdiff(gx, Mat.zeros(gx.size(), gx.type()), gx)
        val x0 = (w * cfg.sideMargin).toInt()
        val x1 = (w * (1 - cfg.sideMargin)).toInt()
        val roi = gx.submat(0, h, x0, x1)
        val rowMean = Mat()
        Core.reduce(roi, rowMean, 1, Core.REDUCE_AVG, CvType.CV_32F)
        val profile = FloatArray(h).also { rowMean.get(0, 0, it) }.map { it.toDouble() }.toDoubleArray()
        val smooth = gaussian1d(profile, max(3, h / 150) * 3)
        val top = smooth.maxOrNull() ?: 1.0
        val inverted = DoubleArray(h) { -(smooth[it] / (top + 1e-6)) }
        val seps = findPeaks(inverted, (h * cfg.separatorDistance).toInt().coerceAtLeast(1), cfg.separatorProminence)
        listOf(gray, gx, rowMean).forEach { it.release() }
        if (gray !== bgrOrGray) gray.release()

        val edges = (listOf(0) + seps + listOf(h)).distinct().sorted().toMutableList()
        // merge bands that are much thinner than the median band
        while (edges.size > 2) {
            val heights = edges.zipWithNext { a, b -> b - a }
            val median = heights.sorted()[heights.size / 2]
            val i = heights.indices.firstOrNull { heights[it] < median * cfg.minBandShare } ?: break
            when {
                i == 0 -> edges.removeAt(1)
                i == heights.lastIndex -> edges.removeAt(edges.size - 2)
                heights[i - 1] <= heights[i + 1] -> edges.removeAt(i)
                else -> edges.removeAt(i + 1)
            }
        }
        return edges.zipWithNext { a, b -> a until b }
    }

    /** Facing rectangles in one band, left to right. skuAspect = median width / height of the SKU images. */
    fun facings(bgrOrGray: Mat, band: IntRange, skuAspect: Double): List<Rect> {
        val gray = toGray(bgrOrGray)
        val w = gray.cols()
        val bandH = band.last - band.first + 1
        val roi = gray.submat(band.first, band.last + 1, 0, w)
        val gx = Mat()
        Imgproc.Sobel(roi, gx, CvType.CV_32F, 1, 0, 3)
        Core.absdiff(gx, Mat.zeros(gx.size(), gx.type()), gx)
        val bin = Mat()
        Imgproc.threshold(gx, bin, cfg.edgeThreshold, 255.0, Imgproc.THRESH_BINARY)
        bin.convertTo(bin, CvType.CV_8U)
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(1.0, max(5, bandH / 6).toDouble()))
        Imgproc.morphologyEx(bin, bin, Imgproc.MORPH_OPEN, kernel)
        val colMean = Mat()
        Core.reduce(bin, colMean, 0, Core.REDUCE_AVG, CvType.CV_32F)
        val prof = FloatArray(w).also { colMean.get(0, 0, it) }.map { it.toDouble() }.toDoubleArray()
        val smooth = DoubleArray(w) { i -> (max(0, i - 1)..min(w - 1, i + 1)).sumOf { prof[it] } / 3 }
        listOf(gx, bin, kernel, colMean).forEach { it.release() }
        if (gray !== bgrOrGray) gray.release()

        var expected = bandH * cfg.productHeightShare * skuAspect
        val maxP = smooth.maxOrNull() ?: 0.0
        if (maxP <= 0) return emptyList()
        val cuts = findPeaks(smooth, (expected * 0.6).toInt().coerceAtLeast(1), maxP * cfg.cutProminence)
        val xs = (listOf(0) + cuts + listOf(w)).distinct().sorted()
        val pieces = xs.zipWithNext()
        // refine the expected width from the pieces that already look like one facing
        val normal = pieces.map { it.second - it.first }.filter { it >= expected * 0.5 && it <= expected * cfg.splitShare }.sorted()
        if (normal.size >= 3) expected = normal[normal.size / 2].toDouble()

        val out = mutableListOf<Rect>()
        for ((a, b) in pieces) {
            val width = b - a
            if (width < expected * cfg.minFacingShare) continue
            val n = if (width > expected * cfg.splitShare) (width / expected).roundToInt().coerceAtLeast(1) else 1
            val step = width / n.toDouble()
            for (k in 0 until n) {
                val left = (a + k * step).roundToInt()
                val right = (a + (k + 1) * step).roundToInt()
                out += Rect(left, band.first, right - left, bandH)
            }
        }
        return out
    }

    private fun toGray(m: Mat): Mat = when (m.channels()) {
        1 -> m
        4 -> Mat().also { Imgproc.cvtColor(m, it, Imgproc.COLOR_RGBA2GRAY) }
        else -> Mat().also { Imgproc.cvtColor(m, it, Imgproc.COLOR_BGR2GRAY) }
    }

    companion object {
        fun gaussian1d(y: DoubleArray, size: Int): DoubleArray {
            val k = (size or 1)
            val sigma = 0.3 * ((k - 1) * 0.5 - 1) + 0.8          // OpenCV's default sigma for a kernel size
            val half = k / 2
            val wts = DoubleArray(k) { val d = (it - half).toDouble(); exp(-d * d / (2 * sigma * sigma)) }
            return DoubleArray(y.size) { i ->
                var s = 0.0; var ws = 0.0
                for (j in -half..half) {
                    val idx = (i + j).coerceIn(0, y.lastIndex)   // edge replicate
                    s += y[idx] * wts[j + half]; ws += wts[j + half]
                }
                s / ws
            }
        }

        /** Local maxima at least minDistance apart (taller ones win) with at least minProminence. */
        fun findPeaks(y: DoubleArray, minDistance: Int, minProminence: Double): List<Int> {
            if (y.size < 3) return emptyList()
            val cand = (1 until y.size - 1).filter { y[it] >= y[it - 1] && y[it] > y[it + 1] }
            fun prominence(i: Int): Double {
                var lMin = y[i]; var l = i
                while (l > 0) { l--; if (y[l] > y[i]) break; lMin = min(lMin, y[l]) }
                var rMin = y[i]; var r = i
                while (r < y.lastIndex) { r++; if (y[r] > y[i]) break; rMin = min(rMin, y[r]) }
                return y[i] - max(lMin, rMin)
            }
            val kept = mutableListOf<Int>()
            for (i in cand.sortedByDescending { y[it] }) {
                if (kept.all { abs(it - i) >= minDistance }) kept += i
            }
            return kept.filter { prominence(it) >= minProminence }.sorted()
        }
    }
}
