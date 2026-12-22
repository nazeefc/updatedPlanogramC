package com.impulse.tamimi.tamimimerchandising.planogram.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OnlineScoringTest {
    private val plan = Placement(2, 3, 5)
    private fun checkPhoto(actual: Placement = plan, visible: String = "Safio milk 185 ml",
        identity: Identity = Identity.EXACT, box: Boolean = true, conflict: Boolean = false) =
        score(plan, actual, identity, "SAFIO UHT MILK PLAIN 18/185ML", visible, box, conflict)

    @Test fun placementIsIndependentOfProductIdentity() {
        assertEquals(Finding.MATCH, checkPhoto())
        assertEquals(Finding.WRONG_SHELF, checkPhoto(plan.copy(shelf = 3)))
        assertEquals(Finding.WRONG_POSITION, checkPhoto(plan.copy(position = 1)))
        assertEquals(Finding.FACING_SHORTAGE, checkPhoto(plan.copy(facings = 2)))
        assertEquals(Finding.PLACEMENT_UNKNOWN, checkPhoto(plan.copy(shelf = 0)))
    }

    @Test fun contradictoryEvidenceCannotBeAMatch() {
        assertEquals(Finding.WRONG_SIZE, checkPhoto(visible = "Safio milk 140ml"))
        assertEquals(Finding.WRONG_VARIANT, checkPhoto(identity = Identity.WRONG_VARIANT))
        assertEquals(Finding.UNCLEAR, checkPhoto(box = false))
        assertEquals(Finding.UNCLEAR, checkPhoto(conflict = true))
        assertEquals(Finding.UNCLEAR, checkPhoto(identity = Identity.MISSING))
        assertEquals(Finding.MISSING, checkPhoto(Placement(0, 0, 0), "", Identity.MISSING, false))
    }

    private fun summary(vararg findings: Finding): ComplianceResult {
        val positions = findings.mapIndexed { i, f ->
            PositionResult("ACH031", i + 1, f.status, "Milk", null, null, null, finding = f)
        }
        return ComplianceResult("ACH031", findings.count { it != Finding.EXTRA }, positions)
    }

    @Test fun coverageExcludesExtrasAndKeepsUnknownsVisible() {
        val result = summary(Finding.MATCH, Finding.WRONG_SHELF, Finding.MISSING,
            Finding.UNCLEAR, Finding.EXTRA)
        assertEquals(75f, result.coveragePercent, 0.01f)
        assertEquals(66.67f, result.productPercent!!, 0.01f)
        assertEquals(33.33f, result.matchPercent!!, 0.01f)
        val unclear = summary(Finding.UNCLEAR)
        assertNull(unclear.productPercent)
        assertNull(unclear.matchPercent)
        assertEquals(0f, unclear.coveragePercent, 0.01f)
    }
}
