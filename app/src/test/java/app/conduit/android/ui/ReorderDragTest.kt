package app.conduit.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ReorderDragTest {
    private val even = listOf(100f, 100f, 100f, 100f)

    @Test fun aRowPassesANeighbourOnceItsEdgeCrossesTheMiddle() {
        assertEquals(1, ReorderDrag.target(even, 1, 0f))
        assertEquals(1, ReorderDrag.target(even, 1, 50f))
        assertEquals(2, ReorderDrag.target(even, 1, 51f))
        assertEquals(3, ReorderDrag.target(even, 1, 151f))
        assertEquals(1, ReorderDrag.target(even, 1, -50f))
        assertEquals(0, ReorderDrag.target(even, 1, -51f))
    }

    @Test fun aRowStaysInItsListAndCanReachBothEnds() {
        assertEquals(-100f, ReorderDrag.clamp(even, 1, -900f))
        assertEquals(200f, ReorderDrag.clamp(even, 1, 900f))
        assertEquals(0, ReorderDrag.target(even, 3, ReorderDrag.clamp(even, 3, -900f)))
        assertEquals(3, ReorderDrag.target(even, 0, ReorderDrag.clamp(even, 0, 900f)))
    }

    @Test fun rowsOfDifferentHeightsStillReachBothEnds() {
        val mixed = listOf(60f, 180f, 60f, 120f)
        for (from in mixed.indices) {
            assertEquals(0, ReorderDrag.target(mixed, from, ReorderDrag.clamp(mixed, from, -900f)))
            assertEquals(3, ReorderDrag.target(mixed, from, ReorderDrag.clamp(mixed, from, 900f)))
        }
    }

    @Test fun theRowsInBetweenStepAsideByTheHeldRowsHeight() {
        val heights = listOf(60f, 180f, 60f, 120f)
        assertEquals(listOf(0f, 0f, -180f, -180f), heights.indices.map { ReorderDrag.shift(heights, 1, 3, it) })
        assertEquals(listOf(120f, 120f, 120f, 0f), heights.indices.map { ReorderDrag.shift(heights, 3, 0, it) })
        assertEquals(listOf(0f, 0f, 0f, 0f), heights.indices.map { ReorderDrag.shift(heights, 2, 2, it) })
    }

    @Test fun moving() {
        assertEquals(listOf("b", "c", "a"), ReorderDrag.moved(listOf("a", "b", "c"), 0, 2))
        assertEquals(listOf("c", "a", "b"), ReorderDrag.moved(listOf("a", "b", "c"), 2, 0))
    }
}
