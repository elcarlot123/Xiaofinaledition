package com.multiai.feature.chat.ui

import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MathFormulaInputTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tappingSameVisualSlotAgainRestoresFocusAfterAnotherSlotWasFocused() {
        composeRule.setContent {
            MathFormulaInput(
                node = MathFormulaNode.Fraction(
                    numerator = MathFormulaNode.Text("a"),
                    denominator = MathFormulaNode.Text("b"),
                ),
                onNodeChange = {},
            )
        }

        composeRule.onNodeWithTag("math_visual_slot_0").performClick()
        composeRule.onNodeWithTag("math_slot_0").assertIsFocused()

        composeRule.onNodeWithTag("math_visual_slot_1").performClick()
        composeRule.onNodeWithTag("math_slot_1").assertIsFocused()

        composeRule.onNodeWithTag("math_visual_slot_0").performClick()
        composeRule.onNodeWithTag("math_slot_0").assertIsFocused()
    }
}
