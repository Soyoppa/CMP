package org.example.project.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.center
import androidx.compose.ui.test.down
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.up
import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import org.example.project.model.CategorySummary

/**
 * The Summary's hold-and-drag-to-combine gesture, driven with synthetic touch input: it has to
 * coexist with the tile's tap (which charts the category) without either firing by mistake.
 */
@OptIn(ExperimentalTestApi::class)
class CategoryBreakdownGestureTest {

    private val categories = listOf(
        CategorySummary(category = "Groceries", spendByPeriod = mapOf("p" to 300.0), countByPeriod = mapOf("p" to 3)),
        CategorySummary(category = "Food", spendByPeriod = mapOf("p" to 200.0), countByPeriod = mapOf("p" to 2)),
    )

    private class Calls {
        val taps = mutableListOf<String>()
        val combined = mutableListOf<Pair<String, String>>()
        val ungroup = mutableListOf<String>()
    }

    private fun androidx.compose.ui.test.ComposeUiTest.show(
        calls: Calls,
        groups: Map<String, List<String>> = emptyMap(),
        data: List<CategorySummary> = categories,
    ) = setContent {
        MaterialTheme {
            CategoryBreakdown(
                categories = data,
                selectedPeriodId = "p",
                selectedCategory = null,
                categoryColors = data.associate { it.category to Color.Gray },
                categoryGroups = groups,
                actionError = null,
                onCategoryTapped = { calls.taps += it },
                onCategoriesCombined = { source, into -> calls.combined += source to into },
                onUngroupRequested = { calls.ungroup += it },
            )
        }
    }

    @Test
    fun tappingATileCharts_itWithoutCombiningAnything() = runComposeUiTest {
        val calls = Calls()
        show(calls)
        onNodeWithText("Food").performClick()
        assertEquals(listOf("Food"), calls.taps)
        assertEquals(emptyList(), calls.combined)
    }

    @Test
    fun holdingATileAndDraggingItOntoAnotherCombinesThem() = runComposeUiTest {
        val calls = Calls()
        show(calls)
        val target = onNodeWithText("Groceries").fetchSemanticsNode().boundsInRoot.center
        val sourceTopLeft = onNodeWithText("Food").fetchSemanticsNode().boundsInRoot.topLeft

        onNodeWithText("Food").performTouchInput {
            down(center)
            advanceEventTime(800) // past the long-press timeout
            moveTo(center + Offset(10f, 0f))
            moveTo(target - sourceTopLeft) // the tile's position is local to the node being driven
            up()
        }
        waitForIdle()

        assertEquals(listOf("Food" to "Groceries"), calls.combined)
        assertEquals(emptyList(), calls.taps) // lifting after a drag isn't also a tap
    }

    @Test
    fun holdingAMainWithoutMovingAsksToUngroupAndDoesNotTap() = runComposeUiTest {
        val calls = Calls()
        show(calls, groups = mapOf("Groceries" to listOf("Rent")))

        onNodeWithText("Groceries").performTouchInput {
            down(center)
            advanceEventTime(800)
            up()
        }
        waitForIdle()

        assertEquals(listOf("Groceries"), calls.ungroup)
        assertEquals(emptyList(), calls.taps)
        assertEquals(emptyList(), calls.combined)
    }

    @Test
    fun aQuickTapOnAMainStillJustCharts_it() = runComposeUiTest {
        val calls = Calls()
        show(calls, groups = mapOf("Groceries" to listOf("Rent")))
        onNodeWithText("Groceries").performClick()
        assertEquals(listOf("Groceries"), calls.taps)
        assertEquals(emptyList(), calls.ungroup)
        // "incl. Rent" is shown so the combined contents are visible at a glance.
        onNode(hasText("incl. Rent")).assertExists()
    }
}
