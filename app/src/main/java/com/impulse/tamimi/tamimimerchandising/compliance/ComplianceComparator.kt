package com.impulse.tamimi.tamimimerchandising.compliance

/**
 * Step 4: planogram facings vs shelf-photo facings -> MATCH / PARTIAL / MISSING / EXTRA,
 * percentages and shelf-wise compliance. Pure Kotlin, unit-tested.
 *
 * Expected products = every SKU of the display (the app's SKU list). Their planogram shelves come from
 * the facings recognised in the planogram image; a SKU of the list that was not found in the planogram
 * image is still expected, with no shelf, and a warning is added.
 *
 *  MATCH   : the SKU is recognised on the shelf with no pack-size conflict.
 *  PARTIAL : (a) the SKU is recognised but OCR shows another pack size (grams / ml), or
 *            (b) the SKU is not recognised, but unknown facings show its brand words and at least
 *                partialLineShare of its product words (OCR "alpro creamy oat" for "Alpro Oat Unsweetened"),
 *                or their best candidate is this SKU with score >= partialScore.
 *                Each unknown facing goes to the missing SKU it fits best (not to the first in the list).
 *  MISSING : neither.
 *  EXTRA   : unknown facings left over, grouped by shelf and OCR label (one product per group).
 *
 *  match % = MATCH / (MATCH + PARTIAL + MISSING) and so on; EXTRA is outside the percentages.
 *  Shelf s: products planned on s -> same shelf (found on photo shelf s) / moved / missing;
 *  shelf % = same / planned; overall = sum(same) / sum(planned).
 *
 * Partial vs extra is a business rule: raise partialLineShare to 1.0 if "Alpro Barista Caramel" in place of
 * "Alpro Barista Oat" must count as EXTRA + MISSING rather than PARTIAL.
 */
class ComplianceComparator(
    private val partialScore: Double = 0.40,
    private val partialLineShare: Double = 0.5,
) {

    fun compare(
        skus: List<SkuInfo>,
        plan: List<Identification>,
        photo: List<Identification>,
        planShelfCount: Int,
        photoShelfCount: Int,
    ): ComplianceReport {
        val warnings = mutableListOf<String>()
        if (planShelfCount != photoShelfCount) {
            warnings += "Planogram has $planShelfCount shelves, photo has $photoShelfCount: shelf numbers are compared from the top"
        }
        plan.filter { it.sku == null }.forEach {
            warnings += "Planogram facing not recognised at shelf ${it.facing.shelf} position ${it.facing.position}" +
                " (best: ${it.best?.name} ${"%.2f".format(it.bestScore)})"
        }
        val brands = TextMatch.brandWords(skus.map { it.name })
        val owner = arrayOfNulls<String>(photo.size)            // upc that claimed each photo facing

        // phase 1: recognised facings
        val recognised = skus.associate { sku -> sku.upc to photo.indices.filter { photo[it].sku?.upc == sku.upc } }
        recognised.forEach { (upc, idx) -> idx.forEach { owner[it] = upc } }

        // phase 2: unknown facings -> best-fitting SKU that was not recognised at all
        val notFound = skus.filter { recognised[it.upc].isNullOrEmpty() }
        val variantOf = HashMap<String, MutableList<Int>>()
        // Best whole-name share per SKU among its unknown facings: 1.0 means every word of the name is on
        // the pack, i.e. the same product in different packaging, which is a MATCH and not a variant.
        val fullName = HashMap<String, Double>()
        for (i in photo.indices) {
            if (photo[i].sku != null) continue
            val best = notFound.map { sku ->
                val share = TextMatch.lineShare(sku.name, photo[i].ocrText, brands[sku.name].orEmpty())
                val byText = if (share >= partialLineShare) share else 0.0
                val byImage = if (photo[i].best?.upc == sku.upc && photo[i].bestScore >= partialScore) photo[i].bestScore else 0.0
                sku to maxOf(byText, byImage)
            }.filter { it.second > 0 }.maxByOrNull { it.second } ?: continue
            variantOf.getOrPut(best.first.upc) { mutableListOf() } += i
            owner[i] = best.first.upc
            val nameShare = TextMatch.lineShare(best.first.name, photo[i].ocrText, brands[best.first.name].orEmpty())
            fullName[best.first.upc] = maxOf(fullName[best.first.upc] ?: 0.0, nameShare)
        }

        val results = mutableListOf<ProductResult>()
        for (sku in skus) {
            val inPlan = plan.filter { it.sku?.upc == sku.upc }
            if (inPlan.isEmpty()) warnings += "${sku.name}: in the SKU list but not found in the planogram image"
            val planShelves = inPlan.map { it.facing.shelf }.toSortedSet()
            val onShelf = recognised[sku.upc].orEmpty()
            val variants = variantOf[sku.upc].orEmpty()
            val exact = onShelf.filter { !photo[it].sizeMismatch }

            val status: Status
            val hits: List<Int>
            var visible = sku.name
            val reason: String
            when {
                exact.isNotEmpty() -> {
                    status = Status.MATCH; hits = onShelf
                    reason = "Recognised on the shelf (${onShelf.size} facing${if (onShelf.size > 1) "s" else ""})"
                }
                onShelf.isNotEmpty() -> {
                    status = Status.PARTIAL; hits = onShelf
                    val sizes = onShelf.flatMap { TextMatch.sizes(photo[it].ocrText) }.distinct()
                    visible = "${sku.name} (pack size on shelf: ${sizes.joinToString { "${fmt(it.amount)} ${it.unit}" }})"
                    reason = "Same product, different pack size"
                }
                variants.isNotEmpty() && (fullName[sku.upc] ?: 0.0) >= FULL_NAME_SHARE -> {
                    status = Status.MATCH; hits = variants
                    reason = "Same name on a different pack (${variants.size} facing${if (variants.size > 1) "s" else ""})"
                }
                variants.isNotEmpty() -> {
                    status = Status.PARTIAL; hits = variants
                    visible = TextMatch.label(photo[variants.first()].ocrText, 5)
                    reason = "Same brand and line, different variant"
                }
                else -> {
                    status = Status.MISSING; hits = emptyList()
                    visible = "Not found"
                    reason = "Not found on the shelf"
                }
            }
            val shelves = hits.map { photo[it].facing.shelf }.toSortedSet()
            val moved = status != Status.MISSING && planShelves.isNotEmpty() && shelves.none { it in planShelves }
            results += ProductResult(
                name = sku.name, upc = sku.upc, status = status,
                planShelves = planShelves, actualShelves = shelves,
                planFacings = inPlan.size, actualFacings = hits.size,
                visibleName = visible,
                visualSimilarity = hits.maxOfOrNull { photo[it].visual },
                reason = reason + if (moved) "; on shelf ${shelves.joinToString()} instead of ${planShelves.joinToString()}" else "",
                planBox = inPlan.firstOrNull()?.facing?.box,
                actualBox = hits.firstOrNull()?.let { photo[it].facing.box },
            )
        }

        // EXTRA: facings nobody claimed, grouped by shelf + OCR label
        val groups = LinkedHashMap<Pair<Int, String>, MutableList<Identification>>()
        photo.indices.filter { owner[it] == null }.forEach { i ->
            groups.getOrPut(photo[i].facing.shelf to TextMatch.label(photo[i].ocrText)) { mutableListOf() } += photo[i]
        }
        groups.forEach { (key, ids) ->
            results += ProductResult(
                name = key.second, upc = null, status = Status.EXTRA,
                planShelves = emptySet(), actualShelves = setOf(key.first),
                planFacings = 0, actualFacings = ids.size,
                visibleName = key.second, visualSimilarity = null,
                reason = "Not in the planogram (${ids.size} facing${if (ids.size > 1) "s" else ""}); OCR: ${ids.first().ocrText.take(60)}",
                planBox = null, actualBox = ids.first().facing.box,
            )
        }

        val shelves = (1..planShelfCount).map { s ->
            val planned = results.filter { it.status != Status.EXTRA && s in it.planShelves }
            val same = planned.filter { it.status != Status.MISSING && s in it.actualShelves }
            val missing = planned.count { it.status == Status.MISSING }
            ShelfResult(s, planned.size, same.size, planned.size - same.size - missing, missing,
                pct(same.size, planned.size), same.map { it.name })
        }
        return ComplianceReport(results, shelves, planShelfCount, photoShelfCount, warnings)
    }

    private fun fmt(v: Double) = if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()

    private companion object {
        /** lineShare at or above this = every word of the SKU name is on the pack. */
        const val FULL_NAME_SHARE = 0.99
    }
}
