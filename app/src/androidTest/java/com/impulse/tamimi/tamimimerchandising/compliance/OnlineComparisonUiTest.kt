package com.impulse.tamimi.tamimimerchandising.compliance

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.impulse.tamimi.tamimimerchandising.planogram.ui.MainActivity
import org.junit.Rule
import org.junit.Test

class OnlineComparisonUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun awaitText(text: String) {
        compose.waitUntil(15_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun open(id: String) {
        compose.onNode(hasSetTextAction()).performTextReplacement(id)
        val card = hasContentDescription("Planogram of $id")
        compose.waitUntil(15_000) { compose.onAllNodes(card).fetchSemanticsNodes().size == 1 }
        compose.onNode(card).performClick()
        awaitText("COMPARE ONLINE")
    }

    @Test fun missingPhotoDisablesComparison() {
        open("ACH245")
        awaitText("Employee photo required for comparison.")
        compose.onNodeWithText("COMPARE ONLINE").assertIsNotEnabled()
    }

    @Test fun comparisonNeedsConfirmationAndCanBeCancelled() {
        open("ACH031")
        awaitText("Planned SKUs (11)")
        compose.onNodeWithText("COMPARE ONLINE").assertIsEnabled().performClick()
        awaitText("Compare with Gemini?")
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Compare with Gemini?").assertDoesNotExist()
        compose.onNodeWithText("COMPARE ONLINE").assertIsEnabled()
    }
}
