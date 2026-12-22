package com.impulse.tamimi.tamimimerchandising.planogram.data

import com.impulse.tamimi.tamimimerchandising.compliance.TextMatch

enum class Finding(val label: String, val status: PositionStatus, val correctProduct: Boolean?) {
    MATCH("Match", PositionStatus.MATCH, true),
    MISSING("Missing", PositionStatus.MISMATCH, false),
    WRONG_PRODUCT("Wrong product", PositionStatus.MISMATCH, false),
    WRONG_SIZE("Wrong size", PositionStatus.MISMATCH, false),
    WRONG_VARIANT("Wrong variant", PositionStatus.MISMATCH, false),
    WRONG_SHELF("Wrong shelf", PositionStatus.MISMATCH, true),
    WRONG_POSITION("Wrong position", PositionStatus.MISMATCH, true),
    FACING_SHORTAGE("Facing shortage", PositionStatus.MISMATCH, true),
    PLACEMENT_UNKNOWN("Product found · placement unclear", PositionStatus.UNCLEAR, true),
    UNCLEAR("Unclear", PositionStatus.UNCLEAR, null),
    EXTRA("Extra", PositionStatus.EXTRA, null)
}

internal data class Placement(val shelf: Int, val position: Int, val facings: Int) {
    fun label(): String {
        fun Int.known() = if (this > 0) toString() else "?"
        return "Shelf ${shelf.known()} · position ${position.known()} · facings ${facings.known()}"
    }
}

internal enum class Identity { EXACT, MISSING, WRONG_PRODUCT, WRONG_SIZE, WRONG_VARIANT, UNCLEAR }

internal fun score(
    expected: Placement, actual: Placement, identity: Identity, name: String,
    visible: String, hasBox: Boolean, conflict: Boolean
): Finding {
    if (conflict || identity == Identity.UNCLEAR) return Finding.UNCLEAR
    if (identity == Identity.MISSING) {
        return if (hasBox || actual.shelf > 0 || actual.facings > 0 || actual.position > 0)
            Finding.UNCLEAR else Finding.MISSING
    }
    if (!hasBox || visible.isBlank()) return Finding.UNCLEAR
    if (identity != Identity.EXACT) return Finding.valueOf(identity.name)
    if (TextMatch.sizeMismatch(name, visible)) return Finding.WRONG_SIZE
    if (expected.shelf == 0 || actual.shelf == 0) return Finding.PLACEMENT_UNKNOWN
    if (expected.shelf != actual.shelf) return Finding.WRONG_SHELF
    if (expected.position > 0 && actual.position > 0 && expected.position != actual.position)
        return Finding.WRONG_POSITION
    if (actual.facings > 0 && actual.facings < expected.facings) return Finding.FACING_SHORTAGE
    if (minOf(expected.position, actual.position, expected.facings, actual.facings) == 0)
        return Finding.PLACEMENT_UNKNOWN
    return Finding.MATCH
}
