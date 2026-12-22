package com.impulse.tamimi.tamimimerchandising.planogram.data

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.impulse.tamimi.tamimimerchandising.compliance.ComplianceReport
import com.impulse.tamimi.tamimimerchandising.compliance.MlKitOcr
import com.impulse.tamimi.tamimimerchandising.compliance.OcrEngine
import com.impulse.tamimi.tamimimerchandising.compliance.PlanogramAnalyzer
import com.impulse.tamimi.tamimimerchandising.compliance.ProductResult
import com.impulse.tamimi.tamimimerchandising.compliance.SkuInfo
import com.impulse.tamimi.tamimimerchandising.compliance.Status
import com.impulse.tamimi.tamimimerchandising.compliance.TfliteEmbedder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.opencv.android.OpenCVLoader
import java.io.File

/**
 * The real comparison: downloads the approved planogram, the employee photo and the SKU images,
 * then runs the OpenCV + ML Kit pipeline in `compliance/` and folds its product-level
 * [ComplianceReport] into the position-level [ComplianceResult] the result screen draws.
 *
 * Every verdict it cannot support honestly becomes [PositionStatus.UNCLEAR] rather than a
 * mismatch: a SKU with no reference image, a display with no employee photo, or a photo the
 * segmenter could not read all produce UNCLEAR, never a false MISMATCH.
 */
class RealComplianceEngine(context: Context) : ComplianceEngine {

    private val appContext = context.applicationContext

    override suspend fun compare(
        display: DisplayEntity,
        skus: List<DisplaySkuEntity>
    ): ComplianceResult = withContext(Dispatchers.Default) {
        // The sheet repeats an article when a display carries several facings of it; the comparator
        // keys products by UPC, so compare one row per article.
        val planned = skus.distinctBy { it.articleNo }

        val photoUrl = display.afterImageUrl
            ?: return@withContext unclear(display, planned, "This display has no employee photo yet, so there is nothing to compare the planogram against.")
        val planogramUrl = display.planogramUrl
            ?: return@withContext unclear(display, planned, "This display has no approved planogram image, so there is nothing to compare the photo against.")

        if (!openCvReady()) {
            return@withContext unclear(display, planned, "OpenCV could not start on this device, so the images could not be analysed.")
        }

        val planogram = loadBitmap(planogramUrl)
            ?: return@withContext unclear(display, planned, "The approved planogram image could not be downloaded.")
        var photo = loadBitmap(photoUrl)
            ?: return@withContext unclear(display, planned, "The employee photo could not be downloaded.")

        // SKU reference images, in parallel. A SKU whose image is missing cannot be recognised, so
        // it is held out of the catalogue and reported UNCLEAR instead of being called a mismatch.
        val skuBitmaps: Map<String, Bitmap> = coroutineScope {
            planned.mapNotNull { sku ->
                val url = sku.skuImageUrl ?: return@mapNotNull null
                async { loadBitmap(url)?.let { sku.articleNo to it } }
            }.awaitAll().filterNotNull().toMap()
        }

        val recognisable = planned.filter { skuBitmaps.containsKey(it.articleNo) }
        val noImage = planned.filter { !skuBitmaps.containsKey(it.articleNo) }
        if (recognisable.isEmpty()) {
            return@withContext unclear(display, planned, "None of the ${planned.size} planned SKUs has a reference image, so nothing could be recognised.")
        }

        val catalogue = recognisable.map { sku ->
            SkuInfo(upc = sku.articleNo, name = sku.skuName) to skuBitmaps.getValue(sku.articleNo)
        }

        val report = try {
            var r = analyzer().use { it.run(catalogue, planogram, photo) }
            if (r.actualShelfCount == 0) {
                // Nothing in the photo was recognised. A store shot is often just too small at the
                // working size, so reload it larger and read it once more before giving up.
                Log.i(TAG, "${display.displayId}: photo read nothing at ${MAX_EDGE}px, retrying at ${RETRY_EDGE}px")
                val bigger = runCatching { loadBitmap(photoUrl, RETRY_EDGE) }.getOrNull()
                if (bigger != null) {
                    photo.recycle()
                    photo = bigger
                    r = analyzer().use { it.run(catalogue, planogram, photo) }
                }
            }
            r
        } catch (e: Exception) {
            Log.w(TAG, "Pipeline failed for ${display.displayId}", e)
            return@withContext unclear(display, planned, "The image analysis failed: ${e.message ?: e.javaClass.simpleName}.")
        } finally {
            skuBitmaps.values.forEach { it.recycle() }
        }

        Log.i(TAG, "${display.displayId}: $report")

        // The comparator calls a SKU MISSING whenever it is not on the shelf - but "not on the
        // shelf" and "the photo could not be read" are different claims, and only the first is a
        // mismatch. When the segmenter kept no shelf band at all it recognised nothing in the
        // photo, so every MISSING is an artefact of that failure. Reporting 0% compliance here
        // would be a verdict the engine never actually reached.
        if (report.actualShelfCount == 0) {
            planogram.recycle()
            photo.recycle()
            return@withContext unclear(
                display,
                planned,
                "The employee photo could not be read: even after enlarging it and trying again, " +
                    "the app recognised none of the planned products in any shelf band, so nothing " +
                    "was judged. The planogram itself read fine (${report.planShelfCount} shelves). " +
                    "This usually means a wide store shot, glare, or an angle the segmenter " +
                    "cannot cut into facings. " + (embedderHint() ?: "")
            )
        }

        val crops = CropStore(appContext, display.displayId)
        val byUpc = recognisable.associateBy { it.articleNo }
        val positions = mutableListOf<PositionResult>()
        var index = 0

        for (product in report.products.filter { it.status != Status.EXTRA }) {
            val sku = product.upc?.let { byUpc[it] }
            index++
            positions += PositionResult(
                displayId = display.displayId,
                position = index,
                status = product.status.toPositionStatus(),
                approvedProduct = product.name,
                approvedImageUrl = sku?.skuImageUrl,
                visibleProduct = product.visibleName,
                visibleImageUrl = product.actualBox?.let { crops.save(photo, it, index) },
                locationLabel = locationLabel(product),
                reason = product.reason
            )
        }

        // SKUs we could not even try: no reference image.
        for (sku in noImage) {
            index++
            positions += PositionResult(
                displayId = display.displayId,
                position = index,
                status = PositionStatus.UNCLEAR,
                approvedProduct = sku.skuName,
                approvedImageUrl = null,
                visibleProduct = null,
                visibleImageUrl = null,
                reason = "No reference image for this SKU, so it could not be looked for."
            )
        }

        // Facings on the shelf that the planogram does not plan at all.
        for (product in report.products.filter { it.status == Status.EXTRA }) {
            index++
            positions += PositionResult(
                displayId = display.displayId,
                position = index,
                status = PositionStatus.EXTRA,
                approvedProduct = "Not planned",
                approvedImageUrl = null,
                visibleProduct = product.visibleName,
                visibleImageUrl = product.actualBox?.let { crops.save(photo, it, index) },
                locationLabel = locationLabel(product),
                reason = product.reason
            )
        }

        planogram.recycle()
        val result = ComplianceResult(
            displayId = display.displayId,
            expected = planned.size,
            positions = positions,
            note = buildNote(report, noImage.size)
        )
        photo.recycle()
        result
    }

    private fun analyzer(): PlanogramAnalyzer {
        val embedder = if (hasEmbedderAsset()) {
            runCatching { TfliteEmbedder(appContext, EMBEDDER_ASSET) }
                .onFailure { Log.w(TAG, "Embedder not usable, falling back to OCR + ORB + colour", it) }
                .getOrNull()
        } else {
            Log.i(TAG, "No $EMBEDDER_ASSET in assets: matching on OCR + ORB + colour only")
            null
        }
        val ocr: OcrEngine = MlKitOcr()
        return PlanogramAnalyzer(appContext, embedder, ocr, minRecognisedShare = 0.0)
    }

    private fun hasEmbedderAsset(): Boolean =
        runCatching { appContext.assets.openFd(EMBEDDER_ASSET).close() }.isSuccess

    private fun buildNote(report: ComplianceReport, withoutImage: Int): String? {
        val parts = mutableListOf<String>()
        if (report.planShelfCount != report.actualShelfCount) {
            parts += "The planogram reads as ${report.planShelfCount} shelves and the photo as " +
                "${report.actualShelfCount}; shelves are lined up from the top."
        }
        if (withoutImage > 0) {
            parts += "$withoutImage planned SKU${if (withoutImage == 1) " has" else "s have"} no " +
                "reference image and could not be looked for."
        }
        embedderHint()?.let { parts += it }
        return parts.joinToString(" ").ifBlank { null }
    }

    private fun embedderHint(): String? =
        if (hasEmbedderAsset()) null
        else "Matching used OCR, packaging keypoints and colour only. Drop a $EMBEDDER_ASSET " +
            "model into assets to add the visual-embedding signal, which is what lifts " +
            "recognition on real store photos."

    private fun locationLabel(product: ProductResult): String? {
        val shelves = product.actualShelves.ifEmpty { product.planShelves }
        if (shelves.isEmpty()) return null
        val shelf = shelves.first()
        return if (product.actualShelves.isEmpty()) {
            "Planned Shelf $shelf (Approved Planogram)"
        } else {
            "Actual Shelf $shelf (Employee Photo)"
        }
    }

    private fun unclear(
        display: DisplayEntity,
        skus: List<DisplaySkuEntity>,
        note: String
    ) = ComplianceResult(
        displayId = display.displayId,
        expected = skus.size,
        positions = skus.mapIndexed { i, sku ->
            PositionResult(
                displayId = display.displayId,
                position = i + 1,
                status = PositionStatus.UNCLEAR,
                approvedProduct = sku.skuName,
                approvedImageUrl = sku.skuImageUrl,
                visibleProduct = null,
                visibleImageUrl = null
            )
        },
        note = note
    )

    /**
     * Coil, with hardware bitmaps off: OpenCV's `Utils.bitmapToMat` and `Bitmap.getPixels`
     * both need a software ARGB_8888 buffer. Oversized shots are scaled down so a 12 MP photo
     * does not blow the heap during segmentation.
     *
     * The memory cache is bypassed on purpose. These bitmaps are recycled when the run ends, and
     * a cached bitmap is the same instance the UI hands to `AsyncImage` - recycling that would
     * crash the next screen that draws the URL. The disk cache still saves the download.
     */
    private suspend fun loadBitmap(url: String, edge: Int = MAX_EDGE): Bitmap? {
        val request = ImageRequest.Builder(appContext)
            .data(url)
            .allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .size(edge)
            .build()
        return when (val result = appContext.imageLoader.execute(request)) {
            is SuccessResult -> result.drawable.toBitmap().let {
                if (it.config == Bitmap.Config.ARGB_8888) it
                else it.copy(Bitmap.Config.ARGB_8888, false)
            }
            is ErrorResult -> {
                Log.w(TAG, "Could not load $url", result.throwable)
                null
            }
        }
    }

    private fun openCvReady(): Boolean {
        synchronized(this) {
            openCvOk?.let { return it }
            val ok = runCatching { OpenCVLoader.initLocal() }
                .onFailure { Log.e(TAG, "OpenCV failed to load", it) }
                .getOrDefault(false)
            openCvOk = ok
            return ok
        }
    }

    private companion object {
        const val TAG = "RealComplianceEngine"

        /**
         * The pipeline's four product verdicts folded onto the four the result screen shows.
         * PARTIAL (right product, wrong pack size or variant) and MISSING both read as MISMATCH:
         * in both cases the planned SKU is not correctly on the shelf. UNCLEAR is never produced
         * here - it is reserved for positions the engine could not honestly judge at all.
         */
        fun Status.toPositionStatus(): PositionStatus = when (this) {
            Status.MATCH -> PositionStatus.MATCH
            Status.PARTIAL -> PositionStatus.MISMATCH
            Status.MISSING -> PositionStatus.MISMATCH
            Status.EXTRA -> PositionStatus.EXTRA
        }

        const val EMBEDDER_ASSET = "sku_embedder.tflite"

        /**
         * Longest edge the pipeline works on. A store photo holds ten shelf bands, so each
         * facing is only a few hundred pixels wide; ORB keypoints and OCR both need the room.
         * 2048 costs ~16 MB per bitmap, which the heap takes comfortably.
         */
        const val MAX_EDGE = 2048

        /** Second attempt when the first read finds nothing. ~48 MB for a 3:4 photo, so only on demand. */
        const val RETRY_EDGE = 3200

        @Volatile
        var openCvOk: Boolean? = null
    }
}

/** Writes the facing crops the result screen shows next to each approved product image. */
internal class CropStore(context: Context, displayId: String) {

    private val dir = File(context.cacheDir, "compare/$displayId").apply {
        deleteRecursively()
        mkdirs()
    }

    fun save(
        photo: Bitmap,
        box: com.impulse.tamimi.tamimimerchandising.compliance.Box,
        index: Int
    ): String? = runCatching {
        val x = box.x.coerceIn(0, photo.width - 1)
        val y = box.y.coerceIn(0, photo.height - 1)
        val w = box.w.coerceAtMost(photo.width - x)
        val h = box.h.coerceAtMost(photo.height - y)
        if (w <= 0 || h <= 0) return null
        val crop = Bitmap.createBitmap(photo, x, y, w, h)
        val file = File(dir, "$index.jpg")
        file.outputStream().use { crop.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        if (crop !== photo) crop.recycle()
        file.toURI().toString()
    }.getOrNull()
}
