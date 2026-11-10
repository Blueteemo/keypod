package com.keypod

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OrderTest {
    /** a fake famous-first source: page p holds the numbers 10(p-1)+1 .. 10p */
    private val source: suspend (Int) -> List<Int> = { p -> (1..10).map { (p - 1) * 10 + it } }

    @Test fun bestKnownIsTheSourceItself() = runBlocking {
        assertEquals((1..10).toList(), Order.BEST.pages(source)(1))
    }

    @Test fun deepCutsSkipTheFamousPages() = runBlocking {
        assertEquals((31..40).toList(), Order.DEEP.pages(source)(1))
    }

    @Test fun mixedAlternatesAndNeverRepeats() = runBlocking {
        val load = Order.MIXED.pages(source)
        val first = load(1)
        assertEquals(listOf(1, 51, 2, 52), first.take(4))
        val all = (1..8).flatMap { load(it) }
        assertEquals(all.size, all.toSet().size)
    }

    @Test fun shuffledCoversTwentyPagesOnce() = runBlocking {
        val load = Order.SHUFFLED.pages(source)
        val all = (1..21).flatMap { load(it) }
        assertEquals((1..200).toSet(), all.toSet())
        assertEquals(200, all.size)
    }

    @Test fun wheelRescaleKeepsTheOldFeel() {
        // old level 2 is the new middle, and an update keeps whatever level felt the same
        assertEquals(5, Controls.migrateLevel(2))
        assertEquals(10, Controls.migrateLevel(5))
        assertTrue(Controls.wheelStep(5) > Controls.wheelStep(6))
        assertTrue(Controls.wheelStep(6) / Controls.wheelStep(5) > 0.85f)
    }
}
