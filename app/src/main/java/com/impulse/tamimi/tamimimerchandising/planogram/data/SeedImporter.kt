package com.impulse.tamimi.tamimimerchandising.planogram.data

import android.content.Context
import android.util.Log
import java.util.Locale

/**
 * Fills the two tables from the sheets of `S507 Display and SKU List.xlsx`, which are
 * shipped as CSV in `assets/seed/`:
 *
 *  - `displays.csv` - "Display Level" sheet, Team 4 rows only (114 displays)
 *  - `skus.csv`     - "SKU Level" sheet, rows belonging to those displays (3440 SKUs)
 *
 * Runs once; after that the tables already have rows and it returns immediately.
 */
object SeedImporter {

    private const val TAG = "SeedImporter"
    private const val DISPLAYS_ASSET = "seed/displays.csv"
    private const val SKUS_ASSET = "seed/skus.csv"

    /** Excel serial dates count days from 1899-12-30; 25569 days later is the Unix epoch. */
    private const val EXCEL_EPOCH_OFFSET_DAYS = 25569.0
    private const val MILLIS_PER_DAY = 86_400_000.0

    suspend fun seedIfEmpty(context: Context, db: PlanogramDatabase) {
        val displayDao = db.displayDao()
        val skuDao = db.displaySkuDao()
        if (displayDao.count() > 0 && skuDao.count() > 0) return

        val skuRows = context.assets.open(SKUS_ASSET).bufferedReader().use { Csv.rows(it) }
        val skus = skuRows.mapNotNull { row ->
            val displayId = row["DisplayID"].orNullIfBlank() ?: return@mapNotNull null
            DisplaySkuEntity(
                displayId = displayId,
                store = row["Store"].orNullIfBlank().orEmpty(),
                merchandiser = row["Merchandiser"].orNullIfBlank().orEmpty(),
                completion = row["Completion"]?.trim()?.toIntOrNull() ?: 0,
                category3 = row["Category3"].orNullIfBlank(),
                articleNo = row["ArticleNo"].orNullIfBlank().orEmpty(),
                skuName = row["SKU"].orNullIfBlank().orEmpty(),
                skuImageUrl = row["SKUImage"].orNullIfBlank()
            )
        }

        val byDisplay = skus.groupBy { it.displayId }

        val displayRows = context.assets.open(DISPLAYS_ASSET).bufferedReader().use { Csv.rows(it) }
        val displays = displayRows.mapNotNull { row ->
            val displayId = row["DisplayID"].orNullIfBlank() ?: return@mapNotNull null
            val own = byDisplay[displayId].orEmpty()
            DisplayEntity(
                displayId = displayId,
                store = row["Store"].orNullIfBlank().orEmpty(),
                team = row["Team"]?.trim()?.toIntOrNull() ?: 0,
                merchandiser = row["Merchandiser"].orNullIfBlank().orEmpty(),
                completion = row["Completion"]?.trim()?.toIntOrNull() ?: 0,
                sheetIndex = row["Idx"]?.trim()?.toIntOrNull() ?: 0,
                planogramUrl = row["Planogram"].orNullIfBlank(),
                afterImageUrl = row["AfterImagePath"].orNullIfBlank(),
                afterImageTime = excelSerialToEpochMillis(row["AfterImageTime"].orNullIfBlank()),
                category = dominantCategory(own),
                skuCount = own.size
            )
        }

        // Displays first: display_skus has a foreign key on display_id.
        displayDao.insertAll(displays)
        skuDao.insertAll(skus.filter { byDisplay.containsKey(it.displayId) })
        Log.i(TAG, "Seeded ${displays.size} displays and ${skus.size} SKU rows")
    }

    private fun excelSerialToEpochMillis(serial: String?): Long? {
        val value = serial?.toDoubleOrNull() ?: return null
        return ((value - EXCEL_EPOCH_OFFSET_DAYS) * MILLIS_PER_DAY).toLong()
    }

    /** The category shared by most SKUs of the display, cleaned up for display. */
    private fun dominantCategory(skus: List<DisplaySkuEntity>): String? =
        skus.mapNotNull { it.category3 }
            .groupingBy { it }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
            ?.let(::prettyCategory)

    /** "4011 CEREAL" -> "Cereal", "4007 COOKIES, CRACKERS" -> "Cookies, Crackers". */
    fun prettyCategory(raw: String): String =
        raw.trim()
            .removePrefix(raw.takeWhile { it.isDigit() })
            .trim()
            .split(" ")
            .joinToString(" ") { word ->
                word.lowercase(Locale.US).replaceFirstChar { it.uppercase() }
            }
            .ifBlank { raw.trim() }
}
