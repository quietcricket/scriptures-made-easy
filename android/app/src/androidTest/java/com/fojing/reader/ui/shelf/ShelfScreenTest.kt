package com.fojing.reader.ui.shelf

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShelfScreenTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun tappingASutraCardOpensThatSutraAtTheBeginning() {
        var opened: Pair<String, Int>? = null
        rule.setContent {
            ShelfScreen(
                state = ShelfUiState(
                    rows = listOf(ShelfRow("xinjing", "般若波罗蜜多心经", 3, 0, false)),
                ),
                onOpenSutra = { slug, seq -> opened = slug to seq },
                onOpenSettings = {},
            )
        }

        rule.onNodeWithText("般若波罗蜜多心经").performClick()

        assertEquals("xinjing" to 0, opened)
    }
}
