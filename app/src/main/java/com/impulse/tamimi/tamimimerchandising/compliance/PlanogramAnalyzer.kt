package com.impulse.tamimi.tamimimerchandising.compliance

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import java.io.Closeable
import java.io.File

/**
 * The whole pipeline, offline:
 *
 *   SKU images ──► SkuCatalog (embedding, ORB, colour, name tokens + grams)
 *   planogram image ─┐
 *   shelf photo  ────┴► ShelfSegmenter: shelves → facings
 *                      ► SkuIdentifier: each facing → SKU or unknown (TFLite + ML Kit/Tesseract + ORB + colour)
 *                      ► shelves with no recognised product are dropped (wall, ceiling, fridge door), the rest numbered from the top
 *   ComplianceComparator ► MATCH / PARTIAL / MISSING / EXTRA, %, shelf-wise %
 *
 * Use (background thread, OpenCV loaded with OpenCVLoader.initLocal()):
 *   PlanogramAnalyzer(context, embedder = TfliteEmbedder(context, "sku_embedder.tflite"),
 *                     ocr = CombinedOcr(MlKitOcr(), TesseractOcr(tessDir))).use { a ->
 *       val report = a.run(skus, planogramBitmap, photoBitmap, debugDir = File(context.getExternalFilesDir(null), "compliance-debug"))
 *       Log.i("Compliance", report.toString())
 *   }
 */
class PlanogramAnalyzer(
    context: Context,
    private val embedder: ImageEmbedder?,
    private val ocr: OcrEngine?,
    private val segmenter: ShelfSegmenter = ShelfSegmenter(),
    private val identifierConfig: SkuIdentifier.Config = SkuIdentifier.Config(),
    private val comparator: ComplianceComparator = ComplianceComparator(),
    /** A shelf band is kept only if at least this share of its facings is recognised. */
    private val minRecognisedShare: Double = 0.2,
) : Closeable {

    private val appContext = context.applicationContext
    private val orb = OrbMatcher()

    fun run(
        skus: List<Pair<SkuInfo, Bitmap>>,
        planogram: Bitmap,
        photo: Bitmap,
        debugDir: File? = null,
    ): ComplianceReport {
        val catalog = SkuCatalog.build(skus, embedder, orb)
        try {
            val identifier = SkuIdentifier(catalog, embedder, ocr, orb, identifierConfig)
            val plan = analyse(planogram, catalog, identifier)
            val shelf = analyse(photo, catalog, identifier)
            val report = comparator.compare(skus.map { it.first }, plan.ids, shelf.ids, plan.shelves, shelf.shelves)
            debugDir?.let { dir ->
                dir.mkdirs()
                overlay(planogram, plan.ids).saveJpeg(File(dir, "planogram-boxes.jpg"))
                overlay(photo, shelf.ids).saveJpeg(File(dir, "photo-boxes.jpg"))
                CsvLog.write(File(dir, "identifications.csv"), plan.ids, shelf.ids)
                File(dir, "report.txt").writeText(report.toString())
                Log.i(TAG, "Debug files in ${dir.absolutePath}")
            }
            return report
        } finally {
            catalog.release()
        }
    }

    class Analysis(val ids: List<Identification>, val shelves: Int)

    /** Shelves → facings → identification; drops bands with too little recognised, renumbers shelves from 1. */
    fun analyse(image: Bitmap, catalog: SkuCatalog, identifier: SkuIdentifier): Analysis {
        val mat = image.toRgbaMat()
        val bands = segmenter.shelfBands(mat)
        val perBand = bands.map { band ->
            segmenter.facings(mat, band, catalog.medianAspect).mapIndexed { i, r ->
                val crop = Bitmap.createBitmap(image, r.x, r.y, r.width, r.height)
                identifier.identify(Facing(0, i + 1, Box(r.x, r.y, r.width, r.height)), crop).also { crop.recycle() }
            }
        }
        mat.release()
        val kept = perBand.filter { ids -> ids.isNotEmpty() && ids.count { it.sku != null } >= ids.size * minRecognisedShare }
        // The photo often shows the next fixture or a fridge door at the sides: unknown facings outside the
        // span of the recognised ones (plus one facing width) are not on this display and are dropped.
        val known = kept.flatten().filter { it.sku != null }.map { it.facing.box }
        val slack = known.map { it.w }.sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] }
        val left = (known.minOfOrNull { it.x } ?: 0) - slack
        val right = (known.maxOfOrNull { it.right } ?: image.width) + slack
        val ids = kept.flatMapIndexed { s, band ->
            band.filter { it.sku != null || (it.facing.box.x >= left && it.facing.box.right <= right) }
                .mapIndexed { p, it -> it.copy(facing = it.facing.copy(shelf = s + 1, position = p + 1)) }
        }
        Log.i(TAG, "bands ${bands.size}, kept ${kept.size}, facings ${ids.size}, recognised ${ids.count { it.sku != null }}")
        return Analysis(ids, kept.size)
    }

    override fun close() {
        embedder?.close()
        ocr?.close()
    }

    companion object {
        const val TAG = "Compliance"

        /** Boxes on the image: green = recognised, red = unknown; label = shelf.position + SKU / best guess. */
        fun overlay(src: Bitmap, ids: List<Identification>): Bitmap {
            val out = src.copy(Bitmap.Config.ARGB_8888, true)
            val c = Canvas(out)
            val stroke = Paint().apply { style = Paint.Style.STROKE; strokeWidth = (src.width / 400f).coerceAtLeast(2f) }
            val text = Paint().apply { color = Color.WHITE; textSize = (src.width / 70f).coerceAtLeast(12f); isAntiAlias = true }
            val bg = Paint().apply { color = Color.argb(170, 0, 0, 0) }
            for (id in ids) {
                val b = id.facing.box
                stroke.color = if (id.sku != null) Color.GREEN else Color.RED
                c.drawRect(b.x.toFloat(), b.y.toFloat(), b.right.toFloat(), b.bottom.toFloat(), stroke)
                val label = "${id.facing.shelf}.${id.facing.position} ${(id.sku ?: id.best)?.name?.take(18) ?: "?"} ${"%.2f".format(id.score)}"
                c.drawRect(b.x.toFloat(), b.y.toFloat(), b.right.toFloat(), b.y + text.textSize * 1.3f, bg)
                c.save(); c.clipRect(b.x, b.y, b.right, b.bottom)
                c.drawText(label, b.x + 3f, b.y + text.textSize, text)
                c.restore()
            }
            return out
        }

        private fun Bitmap.saveJpeg(f: File) = f.outputStream().use { compress(Bitmap.CompressFormat.JPEG, 85, it) }
    }
}

/** One row per facing: open in Excel, mark right / wrong, and set accept / margin from it. */
object CsvLog {
    fun write(file: File, plan: List<Identification>, photo: List<Identification>) {
        fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
        file.bufferedWriter().use { w ->
            w.write("image,shelf,position,x,y,w,h,accepted_sku,best_sku,score,second,visual_cosine,text,orb_inliers,color,size_mismatch,ocr\n")
            for ((name, list) in listOf("planogram" to plan, "photo" to photo)) for (i in list) {
                val b = i.facing.box
                w.write(listOf(name, i.facing.shelf, i.facing.position, b.x, b.y, b.w, b.h,
                    q(i.sku?.name ?: ""), q(i.best?.name ?: ""), "%.3f".format(i.score), "%.3f".format(i.secondScore),
                    "%.3f".format(i.visual), "%.3f".format(i.text), i.orbInliers, "%.3f".format(i.color), i.sizeMismatch,
                    q(i.ocrText)).joinToString(",") + "\n")
            }
        }
    }
}
