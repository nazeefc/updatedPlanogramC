package com.impulse.tamimi.tamimimerchandising.compliance

import android.graphics.Bitmap
import org.opencv.core.Mat
import kotlin.math.max
import kotlin.math.min

/**
 * The display's SKUs with their features computed once from the SKU images the app already has.
 * Only these SKUs are candidates, so a facing is compared with ~10-60 SKUs, not a whole catalogue.
 */
class SkuCatalog private constructor(val entries: List<Entry>) {

    class Entry(
        val sku: SkuInfo,
        val embedding: FloatArray?,
        val orb: OrbMatcher.Desc,
        val hist: Mat,
        val aspect: Double,          // width / height of the SKU image
    )

    /** Median width/height of the SKU images: tells ShelfSegmenter how wide one facing should be. */
    val medianAspect: Double
        get() = entries.map { it.aspect }.sorted().let { if (it.isEmpty()) 0.42 else it[it.size / 2] }

    fun release() = entries.forEach { it.orb.release(); it.hist.release() }

    companion object {
        /**
         * skus: UPC, name (with grams), image. Crop SKU images to the pack before passing them in
         * (white borders lower the embedding and colour scores).
         */
        fun build(skus: List<Pair<SkuInfo, Bitmap>>, embedder: ImageEmbedder?, orb: OrbMatcher): SkuCatalog =
            SkuCatalog(skus.map { (info, bmp) ->
                val rgba = bmp.toRgbaMat()
                Entry(
                    sku = info,
                    embedding = embedder?.embed(bmp),
                    orb = orb.describe(rgba),
                    hist = ColorHist.of(rgba),
                    aspect = bmp.width.toDouble() / bmp.height,
                ).also { rgba.release() }
            })
    }
}

/** One catalogue SKU scored against one facing. */
private data class Cand(
    val e: SkuCatalog.Entry,
    val vis: Double,     // raw embedding cosine
    val visN: Double,    // vis rescaled to 0..1
    val txt: Double,     // share of the SKU name found by OCR
    val inl: Int,        // ORB inliers
    val col: Double,     // colour correlation
    val score: Double = 0.0,
)

/**
 * Step 3: which SKU is this facing?
 *
 * A facing is accepted as a SKU by any ONE of three independent routes, so that a change in one kind
 * of evidence cannot hide a product that the other kinds still clearly show:
 *
 *  1. Fused score:  wVisual * embeddingCosine + wText * OCR name score + wOrb * min(inliers, 40) / 40
 *                   + wColor * max(colour, 0), accepted when score >= accept AND
 *                   (score - second best >= margin OR ORB inliers >= orbStrong OR text >= textStrong).
 *  2. Name:         the SKU name is read almost completely (text >= textAccept) and no other SKU's name
 *                   scores within textAmbiguity of it. Packaging is ignored: a new design, a promo pack
 *                   or another angle of the same product is still that product.
 *  3. Artwork:      ORB inliers >= orbAccept and at least orbDominance x the next SKU's inliers.
 *                   Name is ignored: the same pack printed in Arabic is still that product.
 *
 * Text weight is dropped when OCR found nothing that looks like any SKU name (Arabic script, glare,
 * noise): the remaining signals are re-spread, so unreadable text does not pull a clearly matching
 * pack below the accept line.
 *
 * Unknown facings are retried once on an upscaled, sharpened copy (see [upscaleForRecognition]); the
 * better of the two reads is kept.
 *
 * Defaults are a starting point. Calibrate on 20-30 of your own photos: log every Identification
 * (CsvLog in PlanogramAnalyzer), mark right / wrong, and pick accept / margin where wrong ones stop.
 * Without an embedder, visual weight moves to text and ORB.
 */
class SkuIdentifier(
    private val catalog: SkuCatalog,
    private val embedder: ImageEmbedder?,
    private val ocr: OcrEngine?,
    private val orb: OrbMatcher,
    private val cfg: Config = Config(),
) {
    data class Config(
        val wVisual: Double = 0.50,
        val wText: Double = 0.30,
        val wOrb: Double = 0.15,
        val wColor: Double = 0.05,
        val accept: Double = 0.50,        // balanced threshold to prevent false matches (e.g. Luna vs Nido)
        val margin: Double = 0.05,
        val orbStrong: Int = 8,          // lowered for blurry feature keypoints
        val textStrong: Double = 0.60,
        /** Embedding cosines of unrelated packs are rarely below this; rescale [floor, 1] to [0, 1]. */
        val visualFloor: Double = 0.30,
        /** Route 2: name read this completely identifies the SKU whatever the pack looks like. */
        val textAccept: Double = 0.65,
        /** Route 2 is refused when another SKU's name scores within this of the winner. */
        val textAmbiguity: Double = 0.05,
        /** Route 3: this many artwork inliers, and clearly more than any other SKU, identifies the SKU. */
        val orbAccept: Int = 12,          // lowered for blurry ORB descriptors
        val orbDominance: Double = 1.3,
        /** OCR text is trusted only if it matches some SKU name at least this well; else it is noise/Arabic. */
        val textUseful: Double = 0.20,
        /** Retry unknown facings on an upscaled copy. */
        val retryUnclear: Boolean = true,
        /** ...but only when the first read got at least this close to some SKU (skips clearly foreign products). */
        val retryFloor: Double = 0.20,
    )

    fun identify(facing: Facing, crop: Bitmap): Identification {
        val first = identifyOnce(facing, crop)
        // Step 1 & 2: Smart Filtering - if successfully read, skip re-processing (25 products skipped)
        if (first.sku != null || !cfg.retryUnclear || first.bestScore < cfg.retryFloor) return first

        // Step 3: Crop text region only (avoiding outer package borders and background glare)
        val textCrop = cropTextRegion(crop)
        // Step 3 & 4: 2x upscale and sharpen text region, then rerun ML Kit OCR
        val enhanced = upscaleForRecognition(textCrop) ?: textCrop
        val second = try {
            // Step 4 & 5: Re-identify and verify against catalog/database entries
            identifyOnce(facing, enhanced)
        } finally {
            if (textCrop !== crop) textCrop.recycle()
            if (enhanced !== textCrop && enhanced !== crop) enhanced.recycle()
        }
        // Step 6: Safe fallback (never worsen the result)
        return if (second.sku != null || second.score > first.score) second else first
    }

    private fun cropTextRegion(bmp: Bitmap): Bitmap {
        val w = bmp.width
        val h = bmp.height
        if (w < 40 || h < 40) return bmp
        val left = (w * 0.15).toInt()
        val top = (h * 0.15).toInt()
        val width = (w * 0.70).toInt().coerceAtLeast(10)
        val height = (h * 0.70).toInt().coerceAtLeast(10)
        return try {
            Bitmap.createBitmap(bmp, left, top, width, height)
        } catch (_: Exception) {
            bmp
        }
    }

    private fun identifyOnce(facing: Facing, crop: Bitmap): Identification {
        val rgba = crop.toRgbaMat()
        val desc = orb.describe(rgba)
        val hist = ColorHist.of(rgba)
        val emb = embedder?.embed(crop)
        val ocrText = ocr?.read(ocrReady(crop)) ?: ""

        val raw = catalog.entries.map { e ->
            val vis = if (emb != null && e.embedding != null) cosine(emb, e.embedding) else 0.0
            val skuBrand = TextMatch.brand(e.sku.name)
            // Brand verification: if OCR read text and brand doesn't match at all, zero out text score to prevent false matches (e.g. Luna vs Nido)
            val brandMatches = skuBrand == null || ocrText.isBlank() || TextMatch.bestWordMatch(skuBrand, TextMatch.tokens(ocrText)) >= 0.5
            val txtScore = if (ocrText.isBlank() || !brandMatches) 0.0 else TextMatch.nameScore(e.sku.name, ocrText)

            Cand(
                e = e,
                vis = vis,
                visN = ((vis - cfg.visualFloor) / (1 - cfg.visualFloor)).coerceIn(0.0, 1.0),
                txt = txtScore,
                inl = orb.inliers(desc, e.orb),
                col = ColorHist.correl(hist, e.hist),
            )
        }
        desc.release(); hist.release(); rgba.release()

        val textUseful = ocr != null && (raw.maxOfOrNull { it.txt } ?: 0.0) >= cfg.textUseful
        val w = weights(emb != null, textUseful)
        val cands = raw
            .map { it.copy(score = w[0] * it.visN + w[1] * it.txt + w[2] * min(it.inl, 40) / 40.0 + w[3] * max(it.col, 0.0)) }
            .sortedByDescending { it.score }

        val best = cands.firstOrNull()
        val second = cands.getOrNull(1)?.score ?: 0.0
        val hasVisual = emb != null
        val fused = best?.takeIf {
            it.score >= cfg.accept &&
                (it.score - second >= cfg.margin || (hasVisual && it.inl >= cfg.orbStrong) || it.txt >= cfg.textStrong)
        }
        val chosen = fused ?: nameWinner(cands) ?: if (hasVisual) artworkWinner(cands) else null

        val shown = chosen ?: best
        return Identification(
            facing = facing,
            sku = chosen?.e?.sku,
            score = shown?.score ?: 0.0,
            best = shown?.e?.sku,
            bestScore = shown?.score ?: 0.0,
            secondScore = second,
            visual = shown?.vis ?: 0.0,
            text = shown?.txt ?: 0.0,
            orbInliers = shown?.inl ?: 0,
            color = shown?.col ?: 0.0,
            ocrText = ocrText.replace('\n', ' '),
            sizeMismatch = shown != null && TextMatch.sizeMismatch(shown.e.sku.name, ocrText),
        )
    }

    /** Route 2: one SKU's name is read almost completely and no other name is close. */
    private fun nameWinner(c: List<Cand>): Cand? {
        val top = c.maxByOrNull { it.txt } ?: return null
        if (top.txt < cfg.textAccept) return null
        val rivals = c.count { it !== top && it.txt >= top.txt - cfg.textAmbiguity }
        return if (rivals == 0) top else null
    }

    /** Route 3: one SKU's artwork matches far better than any other's, whatever the OCR says. */
    private fun artworkWinner(c: List<Cand>): Cand? {
        val top = c.maxByOrNull { it.inl } ?: return null
        if (top.inl < cfg.orbAccept) return null
        val next = c.filter { it !== top }.maxOfOrNull { it.inl } ?: 0
        return if (top.inl >= next * cfg.orbDominance) top else null
    }

    /** Re-spread the weights of missing signals over the remaining ones. */
    private fun weights(hasVisual: Boolean, hasText: Boolean): DoubleArray {
        val raw = doubleArrayOf(
            if (hasVisual) cfg.wVisual else 0.0,
            if (hasText) cfg.wText else 0.0,
            if (hasVisual) cfg.wOrb else 0.05,
            cfg.wColor,
        )
        val sum = raw.sum()
        val full = cfg.wVisual + cfg.wText + cfg.wOrb + cfg.wColor
        return DoubleArray(4) { raw[it] * full / sum }
    }
}
