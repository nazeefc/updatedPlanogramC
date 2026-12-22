package com.impulse.tamimi.tamimimerchandising.planogram.data

/** What the app decided about one planned position on the shelf. */
enum class PositionStatus {
    /** The planned SKU is there. */
    MATCH,

    /** Something else is in that position. */
    MISMATCH,

    /** The photo does not show the position well enough to decide. */
    UNCLEAR,

    /** A facing in the photo that the planogram does not plan at all. */
    EXTRA,

    /** No comparison has run yet for this position. */
    NOT_EVALUATED
}

/** One row of the result table: planned product vs. what the photo shows. */
data class PositionResult(
    val displayId: String,
    /** 1-based position in the planned SKU list. */
    val position: Int,
    val status: PositionStatus,
    val approvedProduct: String,
    val approvedImageUrl: String?,
    val visibleProduct: String?,
    val visibleImageUrl: String?,
    /**
     * "Shelf 2, position 3" once the pipeline has read shelf numbers off the images.
     * Null falls back to [position], because the spreadsheet itself carries no shelf numbers.
     */
    val locationLabel: String? = null,
    /** Why the engine decided this, in one line. Shown under the row. */
    val reason: String? = null,
    val articleNo: String? = null,
    val finding: Finding? = null
) {
    val location: String get() = locationLabel ?: "Position $position"
}

data class ComplianceResult(
    val displayId: String,
    val expected: Int,
    val positions: List<PositionResult>,
    /** Anything the user needs to know about how this result was produced. */
    val note: String? = null
) {
    val coveragePercent: Float get() =
        if (expected == 0) 0f else (matchCount + mismatchCount) * 100f / expected
    val productPercent: Float? get() {
        val judged = positions.mapNotNull { it.finding?.correctProduct }
        return if (judged.isEmpty()) null else judged.count { it } * 100f / judged.size
    }
    val matchCount: Int get() = positions.count { it.status == PositionStatus.MATCH }
    val mismatchCount: Int get() = positions.count { it.status == PositionStatus.MISMATCH }
    val unclearCount: Int get() = positions.count { it.status == PositionStatus.UNCLEAR }
    val extraCount: Int get() = positions.count { it.status == PositionStatus.EXTRA }

    /**
     * MATCH / (MATCH + MISMATCH), or null when nothing was actually judged.
     *
     * UNCLEAR is deliberately out of the denominator: it means the engine could not read that
     * position, not that the product was wrong. Counting it would turn "we could not tell" into
     * a compliance failure - a photo the segmenter cannot read would report 0%, which reads as
     * "the shelf is completely wrong". The unclear tally is shown beside the percentage instead.
     */
    val matchPercent: Float?
        get() {
            val denominator = matchCount + mismatchCount
            if (denominator == 0) return null
            return matchCount * 100f / denominator
        }
}

/**
 * Compares the employee photo against the approved planogram.
 *
 * [OnlineComplianceEngine] is the default. [RealComplianceEngine] is the offline baseline.
 */
interface ComplianceEngine {
    suspend fun compare(display: DisplayEntity, skus: List<DisplaySkuEntity>): ComplianceResult
}

/** Reports every planned position as [PositionStatus.NOT_EVALUATED]. Previews and tests only. */
object PendingComplianceEngine : ComplianceEngine {
    override suspend fun compare(
        display: DisplayEntity,
        skus: List<DisplaySkuEntity>
    ): ComplianceResult = ComplianceResult(
        displayId = display.displayId,
        expected = skus.size,
        positions = skus.mapIndexed { index, sku ->
            PositionResult(
                displayId = display.displayId,
                position = index + 1,
                status = PositionStatus.NOT_EVALUATED,
                approvedProduct = sku.skuName,
                approvedImageUrl = sku.skuImageUrl,
                visibleProduct = null,
                visibleImageUrl = null
            )
        }
    )
}
