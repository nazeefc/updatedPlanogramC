package com.impulse.tamimi.tamimimerchandising.compliance

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.impulse.tamimi.tamimimerchandising.planogram.data.PlanogramDatabase
import com.impulse.tamimi.tamimimerchandising.planogram.data.RealComplianceEngine
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.OpenCVLoader
import java.io.File

@RunWith(AndroidJUnit4::class)
class ExportComplianceResultsTest {

    @Test
    fun exportRange() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        org.junit.Assert.assertTrue("OpenCV did not load", OpenCVLoader.initDebug())

        val db = PlanogramDatabase.get(appContext)
        val displayDao = db.displayDao()
        val skuDao = db.displaySkuDao()

        val engine = RealComplianceEngine(appContext)
        val allDisplays = runBlocking { displayDao.all().let { flowList ->
            // collect first emission from flow
            kotlinx.coroutines.flow.first(flowList)
        } }

        val targetDisplays = allDisplays.filter { it.displayId in listOf(
            "ACG926", "ACG927", "ACG929", "ACH013", "ACH015", "ACH017",
            "ACH022", "ACH023", "ACH024", "ACH025", "ACH027", "ACH030",
            "ACH031", "ACH032"
        ) }

        val sb = StringBuilder()
        sb.append("DisplayId,Expected,Match,Mismatch,Unclear,Extra,Percent\n")

        runBlocking {
            for (display in targetDisplays) {
                val skus = skuDao.skus(display.displayId).let { kotlinx.coroutines.flow.first(it) }
                Log.i("ComplianceExport", "Running compare for ${display.displayId} with ${skus.size} skus...")
                val res = try {
                    engine.compare(display, skus)
                } catch (e: Exception) {
                    Log.e("ComplianceExport", "Failed for ${display.displayId}", e)
                    null
                }

                if (res != null) {
                    sb.append("${res.displayId},${res.expected},${res.matchCount},${res.mismatchCount},${res.unclearCount},${res.extraCount},${res.matchPercent ?: 0f}\n")
                } else {
                    sb.append("${display.displayId},0,0,0,0,0,0\n")
                }
            }
        }

        val outFile = File(appContext.getExternalFilesDir(null), "compliance_export.csv")
        outFile.writeText(sb.toString())
        Log.i("ComplianceExport", "Exported results to ${outFile.absolutePath}")
    }
}
