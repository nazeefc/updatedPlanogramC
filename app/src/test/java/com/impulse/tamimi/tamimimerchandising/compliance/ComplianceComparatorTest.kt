package com.impulse.tamimi.tamimimerchandising.compliance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComplianceComparatorTest {

    private val oat = SkuInfo("1", "Alpro Oat Unsweetened 1L")
    private val soya = SkuInfo("2", "Alpro Soya Unsweetened 1L")
    private val cheerios = SkuInfo("3", "Nestle Honey Cheerios 375g")
    private val rudeAlmond = SkuInfo("4", "Rude Health Almond Barista 1L")
    private val koita = SkuInfo("5", "Koita Lactose Free Milk 1L")
    private val skus = listOf(oat, soya, cheerios, rudeAlmond, koita)

    private fun id(shelf: Int, pos: Int, sku: SkuInfo?, ocr: String = "", sizeMismatch: Boolean = false,
                   best: SkuInfo? = sku, bestScore: Double = if (sku != null) 0.8 else 0.2) =
        Identification(Facing(shelf, pos, Box(pos * 60, shelf * 200, 60, 190)), sku, bestScore, best, bestScore,
            0.1, 0.7, 0.5, 10, 0.3, ocr, sizeMismatch)

    // planogram: shelf 1 = oat, oat, soya ; shelf 2 = cheerios, rude almond, koita
    private val plan = listOf(
        id(1, 1, oat), id(1, 2, oat), id(1, 3, soya),
        id(2, 1, cheerios), id(2, 2, rudeAlmond), id(2, 3, koita),
    )

    // photo: shelf 1 = soya (right shelf), creamy oat (variant), almond breeze (extra)
    //        shelf 2 = cheerios but 600g, rude health almond organic (variant), soya (moved copy)
    private val photo = listOf(
        id(1, 1, soya), id(1, 2, null, "alpro creamy OAT"), id(1, 3, null, "Almond Breeze Vanilla"),
        id(2, 1, cheerios, "Honey Cheerios 600g", sizeMismatch = true),
        id(2, 2, null, "RUDE HEALTH Almond Organic"), id(2, 3, soya),
    )

    @Test
    fun productWise() {
        val r = ComplianceComparator().compare(skus, plan, photo, 2, 2)
        println(r)
        val byName = r.products.associateBy { it.name }
        assertEquals(Status.PARTIAL, byName.getValue(oat.name).status)
        assertEquals(Status.MATCH, byName.getValue(soya.name).status)
        assertEquals(Status.PARTIAL, byName.getValue(cheerios.name).status)
        assertTrue(byName.getValue(cheerios.name).visibleName.contains("600 g"))
        assertEquals(Status.PARTIAL, byName.getValue(rudeAlmond.name).status)
        assertEquals(Status.MISSING, byName.getValue(koita.name).status)
        assertEquals(Status.EXTRA, byName.getValue("Almond Breeze Vanilla").status)
        assertEquals(5, r.total)
        assertEquals(1, r.matched); assertEquals(3, r.partial); assertEquals(1, r.missing); assertEquals(1, r.extra)
        assertEquals(20.0, r.matchPct, 0.0001)
        assertEquals(60.0, r.partialPct, 0.0001)
        assertEquals(20.0, r.missingPct, 0.0001)
        assertEquals(setOf(1, 2), byName.getValue(soya.name).actualShelves)
        assertTrue(byName.getValue(soya.name).onPlannedShelf)
    }

    @Test
    fun shelfWise() {
        val r = ComplianceComparator().compare(skus, plan, photo, 2, 2)
        // shelf 1 planned: oat (variant on shelf 1), soya (on shelf 1) -> 2/2
        // shelf 2 planned: cheerios (shelf 2), rude almond (shelf 2), koita (missing) -> 2/3
        assertEquals(listOf(2, 3), r.shelves.map { it.planned })
        assertEquals(listOf(2, 2), r.shelves.map { it.sameShelf })
        assertEquals(listOf(0, 1), r.shelves.map { it.missing })
        assertEquals(listOf(100.0, 66.7), r.shelves.map { it.percent })
        assertEquals(80.0, r.shelfPct, 0.0001)
    }

    @Test
    fun strictPartialRuleTurnsVariantsIntoExtra() {
        val r = ComplianceComparator(partialLineShare = 1.0).compare(skus, plan, photo, 2, 2)
        val byName = r.products.associateBy { it.name }
        assertEquals(Status.MISSING, byName.getValue(oat.name).status)
        assertEquals(3, r.extra)
    }

    @Test
    fun warnsWhenPlanogramFacingUnknown() {
        val r = ComplianceComparator().compare(skus, plan + id(1, 4, null, "?"), photo, 2, 3)
        assertEquals(2, r.warnings.size)
    }
}
