package com.impulse.tamimi.tamimimerchandising.compliance

import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.OpenCVLoader
import java.io.File

/**
 * Runs the whole offline pipeline on a device with your own test images, so you can check it in Android Studio.
 *
 * Put in app/src/androidTest/assets/compliance/<case>/:
 *   planogram.jpg                      approved planogram image
 *   photo.jpg                          employee shelf photo
 *   skus/<UPC>__<SKU name>.png         one image per SKU, file name = UPC + "__" + name with grams,
 *                                      e.g. 7613034389138__Nestle Cheerios Honey Nut 375GM.png
 * and the embedding model in app/src/main/assets/sku_embedder.tflite (or set EMBEDDER = null).
 * Tesseract: tessdata/eng.traineddata under the app's files dir (or remove TesseractOcr below).
 *
 * Run: right-click -> Run. Output in logcat (tag Compliance) and on the device:
 *   /sdcard/Android/data/<app id>/files/compliance-debug/<case>/
 *     report.txt              percentages, shelf-wise table, every product with reason
 *     planogram-boxes.jpg     detected facings on the planogram (green = recognised, red = unknown)
 *     photo-boxes.jpg         same on the photo
 *     identifications.csv     scores of every facing: use it to tune SkuIdentifier.Config thresholds
 *   adb pull /sdcard/Android/data/com.impulse.tamimi.tamimimerchandising/files/compliance-debug
 */
@RunWith(AndroidJUnit4::class)
class PlanogramComplianceDeviceTest {

    private val testCtx = InstrumentationRegistry.getInstrumentation().context      // androidTest assets
    private val appCtx = InstrumentationRegistry.getInstrumentation().targetContext  // app assets / files

    @Test
    fun allCases() {
        assertTrue("OpenCV did not load", OpenCVLoader.initDebug())   // initLocal() on OpenCV 4.9+
        val cases = testCtx.assets.list("compliance").orEmpty()
        assertTrue("No test case in androidTest/assets/compliance", cases.isNotEmpty())
        for (case in cases) runCase(case)
    }

    private fun runCase(case: String) {
        val base = "compliance/$case"
        fun bitmap(path: String) = testCtx.assets.open(path).use { BitmapFactory.decodeStream(it) }
        val skus = testCtx.assets.list("$base/skus").orEmpty().sorted().map { file ->
            val stem = file.substringBeforeLast('.')
            val upc = stem.substringBefore("__")
            val name = stem.substringAfter("__", stem)
            SkuInfo(upc, name) to bitmap("$base/skus/$file")
        }
        val tessDir = appCtx.filesDir.absolutePath   // must contain tessdata/eng.traineddata
        val ocr = if (File(tessDir, "tessdata/eng.traineddata").exists())
            CombinedOcr(MlKitOcr(), TesseractOcr(tessDir)) else MlKitOcr()
        val embedder = runCatching { TfliteEmbedder(appCtx, EMBEDDER) }
            .onFailure { Log.w(PlanogramAnalyzer.TAG, "No embedder ($EMBEDDER): visual weight goes to OCR/ORB", it) }
            .getOrNull()

        val start = System.currentTimeMillis()
        val report = PlanogramAnalyzer(appCtx, embedder, ocr).use { analyzer ->
            analyzer.run(
                skus = skus,
                planogram = bitmap("$base/planogram.jpg"),
                photo = bitmap("$base/photo.jpg"),
                debugDir = File(appCtx.getExternalFilesDir(null), "compliance-debug/$case"),
            )
        }
        Log.i(PlanogramAnalyzer.TAG, "[$case] ${System.currentTimeMillis() - start} ms\n$report")
        assertTrue("[$case] no planogram product found", report.total > 0)
    }

    companion object {
        const val EMBEDDER = "sku_embedder.tflite"
    }
}
