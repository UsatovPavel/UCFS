package parser.relation.value

import org.junit.jupiter.api.Test
import org.ucfs.input.relation.FiniteRelation
import org.ucfs.input.relation.FiniteRelationValuePool
import java.util.BitSet
import kotlin.test.*

class FiniteRelationValuePoolTest {
    private fun tags(vararg values: Int) = BitSet().apply { values.forEach(::set) }
    private fun row(from: Int, to: Int) = FiniteRelation.Builder().apply { addRow(from, tags(to)) }.build()

    @Test fun equalImmutableIdentityAndMixedValuesReuseTheirFirstSnapshot() {
        val pool = FiniteRelationValuePool()
        val source = tags(2, 3)
        val mixed = FiniteRelation.Builder().apply { addRow(1, source) }.build()
        val retained = pool.intern(mixed)
        source.set(99)
        val equal = FiniteRelation.Builder().apply { addRow(1, tags(2, 3)) }.build()
        assertSame(retained, pool.intern(equal))
        assertEquals(setOf(1 to 2, 1 to 3), retained.pairs().toSet())
        retained.range().clear()
        assertEquals(setOf(1 to 2, 1 to 3), retained.pairs().toSet())
        val identity = FiniteRelation.identity(tags(0, 100))
        assertSame(identity, pool.intern(identity))
        assertSame(identity, pool.intern(FiniteRelation.identity(tags(0, 100))))
        assertEquals(2, pool.snapshot().retainedEntries)
    }

    @Test fun collidingHashesNeverMergeDifferentCorrelations() {
        val a = row(0, 1); val b = row(3, 0)
        assertEquals(a.hashCode(), b.hashCode(), "literal collision must exercise exact equality")
        val pool = FiniteRelationValuePool()
        assertSame(a, pool.intern(a)); assertSame(b, pool.intern(b))
        assertNotSame(pool.intern(row(0, 1)), pool.intern(row(3, 0)))
        assertEquals(setOf(0 to 1), pool.intern(a).pairs().toSet())
        assertEquals(setOf(3 to 0), pool.intern(b).pairs().toSet())
    }

    @Test fun entryAndWordLimitsBypassOnlyTheCacheAndPreserveEveryPair() {
        for (pool in listOf(FiniteRelationValuePool(maxEntries = 1, maxPayloadWords = 8),
                FiniteRelationValuePool(maxEntries = 8, maxPayloadWords = 1))) {
            val small = FiniteRelation.identity(tags(0))
            val wide = FiniteRelation.identity(tags(100))
            assertSame(small, pool.intern(small))
            assertSame(wide, pool.intern(wide))
            assertTrue(wide.contains(100, 100))
            val again = FiniteRelation.identity(tags(100))
            assertSame(again, pool.intern(again), "full cache must return the exact unmodified candidate")
            assertEquals(1, pool.snapshot().retainedEntries)
            assertEquals(1L, pool.snapshot().retainedPayloadWords)
            assertEquals(2L, pool.snapshot().bypassed)
        }
    }

    private fun column(first: Int, count: Int): FiniteRelation = FiniteRelation.Builder().apply {
        val target = tags(0)
        repeat(count) { addRow(first + it, target) }
    }.build()

    @Test fun oneHugeSharedColumnBypassesTheCacheDespiteOnePayloadWord() {
        val value = column(1, 65_537)
        assertEquals(1L, value.payloadWords, "shared row bitmap must expose the metadata/payload distinction")
        val pool = FiniteRelationValuePool()
        assertSame(value, pool.intern(value))
        assertEquals(65_537, value.pairs().count())
        assertEquals(0, pool.snapshot().retainedEntries, "row metadata must have its own finite budget")
    }

    @Test fun rowMetadataBudgetCountsTheSumAcrossDifferentCachedRelations() {
        val a = column(1, 32_769); val b = column(40_000, 32_769)
        val pool = FiniteRelationValuePool()
        assertSame(a, pool.intern(a)); assertSame(b, pool.intern(b))
        assertEquals(1L, a.payloadWords); assertEquals(1L, b.payloadWords)
        assertEquals(1, pool.snapshot().retainedEntries, "shared bitmap rows still consume one map entry each")
        assertEquals(1L, pool.snapshot().bypassed)
        assertEquals(32_769, b.pairs().count())
    }

    @Test fun zeroLimitsDisableRetentionAndNegativeLimitsAreRejected() {
        assertFailsWith<IllegalArgumentException> { FiniteRelationValuePool(maxEntries = -1) }
        assertFailsWith<IllegalArgumentException> { FiniteRelationValuePool(maxPayloadWords = -1) }
        val pool = FiniteRelationValuePool(maxEntries = 0, maxPayloadWords = 0)
        val a = row(0, 1); val b = row(0, 1)
        assertSame(a, pool.intern(a)); assertSame(b, pool.intern(b))
        assertSame(FiniteRelation.EMPTY, pool.intern(FiniteRelation.EMPTY))
        assertEquals(0, pool.snapshot().retainedEntries)
        assertEquals(0L, pool.snapshot().retainedPayloadWords)
        assertEquals(a, b)
    }
}
