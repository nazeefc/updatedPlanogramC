package com.impulse.tamimi.tamimimerchandising.compliance

/*
 * Plain data types used by every step. No Android classes here, so the matching and counting
 * logic (TextMatch, ComplianceComparator) runs in local JVM unit tests.
 */

/** One SKU of the display: what the app already has (UPC, name with grams). The image lives in SkuCatalog. */
data class SkuInfo(val upc: String, val name: String)

/** Pixel rectangle in the image it was found in. */
data class Box(val x: Int, val y: Int, val w: Int, val h: Int) {
    val right get() = x + w
    val bottom get() = y + h
}

/** One product facing found in an image. shelf = 1 for the top shelf, position = 1 for the leftmost facing. */
data class Facing(val shelf: Int, val position: Int, val box: Box)

/**
 * What one facing was recognised as.
 * sku       = accepted SKU, or null when the evidence was too weak ("unknown product").
 * best      = best candidate even when not accepted, with its score (used for PARTIAL pairing and debugging).
 * visual    = embedding cosine similarity with the SKU image (TFLite).
 * text      = how much of the SKU name the OCR found (0..1).
 * orbInliers= ORB keypoint matches that survive RANSAC (packaging artwork match).
 * color     = HSV histogram correlation (-1..1).
 * sizeMismatch = OCR read a pack size (g / ml / L) and it differs from the size in the SKU name.
 */
data class Identification(
    val facing: Facing,
    val sku: SkuInfo?,
    val score: Double,
    val best: SkuInfo?,
    val bestScore: Double,
    val secondScore: Double,
    val visual: Double,
    val text: Double,
    val orbInliers: Int,
    val color: Double,
    val ocrText: String,
    val sizeMismatch: Boolean,
)

enum class Status { MATCH, PARTIAL, MISSING, EXTRA }

data class ProductResult(
    val name: String,
    val upc: String?,
    val status: Status,
    val planShelves: Set<Int>,
    val actualShelves: Set<Int>,
    val planFacings: Int,
    val actualFacings: Int,
    /** What is on the shelf in its place: SKU name, or the OCR text of an unknown / variant product. */
    val visibleName: String,
    /** Best embedding cosine between planogram and shelf facings of this product, null when not on the shelf. */
    val visualSimilarity: Double?,
    val reason: String,
    val planBox: Box?,
    val actualBox: Box?,
) {
    val onPlannedShelf: Boolean
        get() = (status == Status.MATCH || status == Status.PARTIAL) && actualShelves.any { it in planShelves }
}

data class ShelfResult(
    val shelf: Int,
    val planned: Int,
    val sameShelf: Int,
    val moved: Int,
    val missing: Int,
    val percent: Double,
    val sameShelfProducts: List<String>,
)

data class ComplianceReport(
    val products: List<ProductResult>,
    val shelves: List<ShelfResult>,
    val planShelfCount: Int,
    val actualShelfCount: Int,
    val warnings: List<String>,
) {
    private fun count(s: Status) = products.count { it.status == s }
    val matched get() = count(Status.MATCH)
    val partial get() = count(Status.PARTIAL)
    val missing get() = count(Status.MISSING)
    val extra get() = count(Status.EXTRA)
    /** Planogram products only: MATCH + PARTIAL + MISSING. EXTRA is not part of the percentages. */
    val total get() = matched + partial + missing
    val matchPct get() = pct(matched, total)
    val partialPct get() = pct(partial, total)
    val missingPct get() = pct(missing, total)
    val shelfSlots get() = shelves.sumOf { it.planned }
    val shelfSame get() = shelves.sumOf { it.sameShelf }
    val shelfPct get() = pct(shelfSame, shelfSlots)

    override fun toString(): String = buildString {
        append("Total $total | Match $matched ($matchPct%) | Partial $partial ($partialPct%) | ")
        append("Missing $missing ($missingPct%) | Extra $extra | Shelf $shelfSame/$shelfSlots ($shelfPct%)")
        append(" | shelves plan $planShelfCount / photo $actualShelfCount")
        shelves.forEach {
            append("\nShelf ${it.shelf}: planned ${it.planned}, same ${it.sameShelf}, moved ${it.moved}, missing ${it.missing} -> ${it.percent}%")
        }
        products.forEach { append("\n  ${it.status} ${it.name} | plan ${it.planShelves} | shelf ${it.actualShelves} | ${it.reason}") }
        warnings.forEach { append("\n  WARNING $it") }
    }
}

/** Percentage rounded half-up to one decimal. */
fun pct(part: Int, whole: Int): Double = if (whole == 0) 0.0 else Math.round(part * 1000.0 / whole) / 10.0
