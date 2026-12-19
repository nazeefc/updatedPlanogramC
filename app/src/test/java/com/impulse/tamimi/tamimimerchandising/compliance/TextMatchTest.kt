package com.impulse.tamimi.tamimimerchandising.compliance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextMatchTest {

    @Test
    fun readsPackSizesFromNames() {
        assertEquals(setOf(TextMatch.Size(375.0, "g")), TextMatch.sizes("NESTLE COCOA PUFFS CEREALS 12/375G"))
        assertEquals(setOf(TextMatch.Size(375.0, "g")), TextMatch.sizes("Nestle Cheerios CRL Honey Nut W/ 375GM"))
        assertEquals(setOf(TextMatch.Size(1000.0, "ml")), TextMatch.sizes("Alpro Soya Unsweetened 1L"))
        assertEquals(setOf(TextMatch.Size(946.0, "ml")), TextMatch.sizes("Kirkland Organic Soy 946 ml"))
        assertEquals(setOf(TextMatch.Size(1500.0, "ml")), TextMatch.sizes("Water 1.5 Ltr"))
        assertTrue(TextMatch.sizes("Cheerios 8 vitamins").isEmpty())
    }

    @Test
    fun nameScoreToleratesOcrNoise() {
        assertTrue(TextMatch.nameScore("Alpro Barista Coconut 1L", "mer alpro BARISTA COCONUT tiie") > 0.95)
        // OCR keeps part of a word ("HEALT"), brand counts double
        assertEquals(0.6, TextMatch.nameScore("Rude Health Almond Organic 1L", "HEALT RUDE Hie"), 0.05)
        assertEquals(0.0, TextMatch.nameScore("Koita Almond 1L", "alpro BARISTA SOYA"), 0.0001)
        assertEquals(0.0, TextMatch.nameScore("Koita Almond 1L", ""), 0.0001)
    }

    @Test
    fun sizeMismatchOnlyWhenOcrShowsAnotherSize() {
        assertTrue(TextMatch.sizeMismatch("Honey Cheerios 375g", "Honey Cheerios 600g"))
        assertFalse(TextMatch.sizeMismatch("Honey Cheerios 375g", "Honey Cheerios 375 g"))
        assertFalse(TextMatch.sizeMismatch("Honey Cheerios 375g", "Honey Cheerios 8 vitamins"))
        assertFalse(TextMatch.sizeMismatch("Alpro Soya 1L", "alpro soya 1000ml"))
    }

    @Test
    fun brandWordsComeFromTheSkuList() {
        val names = listOf("Rude Health Coconut Barista", "Rude Health Almond Barista", "Rude Health Cashew",
            "Alpro Oat Unsweetened 1L", "Alpro Barista Oat 1L", "Nutpods French Vanilla")
        val b = TextMatch.brandWords(names)
        assertEquals(listOf("rude", "health"), b["Rude Health Cashew"])
        assertEquals(listOf("alpro"), b["Alpro Oat Unsweetened 1L"])
        assertEquals(listOf("nutpods"), b["Nutpods French Vanilla"])
    }

    @Test
    fun lineShareSeparatesVariantsFromOtherProducts() {
        val alpro = listOf("alpro")
        val rude = listOf("rude", "health")
        assertEquals(0.5, TextMatch.lineShare("Alpro Oat Unsweetened 1L", "alpro creamy oat", alpro), 0.0001)
        assertEquals(0.0, TextMatch.lineShare("Alpro Oat Unsweetened 1L", "alpro barista caramel", alpro), 0.0001)
        assertEquals(0.5, TextMatch.lineShare("Rude Health Almond Barista", "RUDE HEALTH Almond Organic", rude), 0.0001)
        assertEquals(0.0, TextMatch.lineShare("Rude Health Coconut Barista", "RUDE HEALTH Hazelnut", rude), 0.0001)
        assertEquals(0.0, TextMatch.lineShare("Rude Health Almond Barista", "almond breeze vanilla", rude), 0.0001)
    }

    @Test
    fun labelsUnknownProducts() {
        assertEquals("Almond Breeze Vanilla", TextMatch.label("Almond\nBreeze 60 Vanilla"))
        assertEquals("Unrecognised product", TextMatch.label(""))
    }
}
