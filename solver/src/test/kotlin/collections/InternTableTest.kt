package collections

import org.junit.jupiter.api.Test
import org.ucfs.collections.InternTable
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InternTableTest {
    @Test
    fun hashGuardSkipsEqualityForDifferentHashesInTheSameSlot() {
        val table = InternTable<Key>(4, hashGuard = true)
        val first = Key(1, 0)
        assertTrue(table.addIfAbsent(first))
        assertTrue(table.addIfAbsent(Key(2, 4)))
        assertEquals(0, first.comparisons)

        assertFalse(table.addIfAbsent(Key(1, 0)))
        assertEquals(1, first.comparisons)
    }

    @Test
    fun distinctKeysWithTheSameHashSurviveGrowth() {
        for (hashGuard in listOf(false, true)) {
            val table = InternTable<Key>(4, hashGuard = hashGuard)
            for (id in 0 until 256) assertTrue(table.addIfAbsent(Key(id, Int.MIN_VALUE)))
            for (id in 255 downTo 0) assertFalse(table.addIfAbsent(Key(id, Int.MIN_VALUE)))
            assertTrue(table.addIfAbsent(Key(256, Int.MIN_VALUE)))
        }
    }

    private class Key(val id: Int, val hash: Int) {
        var comparisons = 0

        override fun hashCode() = hash

        override fun equals(other: Any?): Boolean {
            comparisons++
            return other is Key && id == other.id
        }
    }
}
