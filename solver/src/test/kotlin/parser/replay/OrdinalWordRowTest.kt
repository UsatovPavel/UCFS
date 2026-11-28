package parser.replay

import java.util.ConcurrentModificationException
import org.junit.jupiter.api.Test
import org.ucfs.parser.recognition.OrdinalCacheBudget
import org.ucfs.parser.recognition.OrdinalWordRow
import org.ucfs.parser.recognition.OrdinalWordRow.AddResult.*
import kotlin.test.*

/** PREPARED ONLY: proposed internal API, not installed or compiled during macro. */
class OrdinalWordRowTest {
    private fun row(budget: OrdinalCacheBudget) = assertNotNull(OrdinalWordRow.create(budget))
    private fun values(row: OrdinalWordRow): Set<Int> = HashSet<Int>().also { out -> row.forEach { out.add(it) } }

    // Unknown ordinals must not look present in a complete index.
    @Test fun emptyRowsContainNoEndpoint() {
        val r = row(OrdinalCacheBudget(4096))
        assertEquals(emptySet(), values(r)); assertEquals(0, r.entryCount); assertEquals(0, r.wordCount)
        for (ordinal in listOf(0, 63, 64, Int.MAX_VALUE)) assertFalse(r.contains(ordinal))
    }

    @Test fun bitAndWordBoundariesPreserveExactlyTheInsertedValues() {
        val r = row(OrdinalCacheBudget(4096))
        for (v in listOf(0, 63, 64, 129)) assertEquals(Added, r.add(v))
        assertEquals(setOf(0, 63, 64, 129), values(r)); assertEquals(4, r.entryCount); assertEquals(3, r.wordCount)
        for (v in listOf(1, 62, 65, 128, 130)) assertFalse(r.contains(v))
    }

    @Test fun everyBitOfDenseWordsSurvivesIterationAndDuplicates() {
        val r = row(OrdinalCacheBudget(4096))
        for (v in 0..129) assertEquals(Added, r.add(v))
        val before = r.retainedBytes
        for (v in 0..129) assertEquals(Present, r.add(v))
        assertEquals(before, r.retainedBytes); assertEquals((0..129).toSet(), values(r))
        assertEquals(130, r.entryCount); assertEquals(3, r.wordCount)
    }

    // No array proportional to the largest ordinal is allowed for a sparse row.
    @Test fun twoFarApartWordsFitWithinTheTinyBudget() {
        val b = OrdinalCacheBudget(256); val r = row(b)
        assertEquals(Added, r.add(0)); assertEquals(Added, r.add(Int.MAX_VALUE))
        assertEquals(setOf(0, Int.MAX_VALUE), values(r)); assertEquals(2, r.wordCount)
        assertTrue(b.currentBytes <= 256); assertEquals(r.retainedBytes, b.currentBytes)
    }

    @Test fun differenceUsesExactMembershipAcrossWords() {
        val b = OrdinalCacheBudget(4096); val e = row(b); val a = row(b)
        listOf(0, 1, 63, 64, 129).forEach { assertEquals(Added, e.add(it)) }
        listOf(0, 1, 64).forEach { assertEquals(Added, a.add(it)) }
        val actual = ArrayList<Int>(); e.forEachNotIn(a) { actual.add(it) }
        assertEquals(setOf(63, 129), actual.toSet()); assertEquals(2, actual.size)
        assertEquals(setOf(0, 1, 63, 64, 129), values(e)); assertEquals(setOf(0, 1, 64), values(a))
    }

    @Test fun selfDifferenceIsEmptyWithoutChangingTheRow() {
        val r = row(OrdinalCacheBudget(4096)); listOf(1, 64, Int.MAX_VALUE).forEach { r.add(it) }
        val actual = ArrayList<Int>(); r.forEachNotIn(r) { actual.add(it) }
        assertTrue(actual.isEmpty()); assertEquals(setOf(1, 64, Int.MAX_VALUE), values(r))
    }

    @Test fun growthRefusalPreservesEveryOldBitAndDoesNotPretendTheNewOneExists() {
        // Model: row64 + old arrays(32+4*12)=144. Replacement arrays32+8*12=128
        // need272 transient bytes, above256, although the final192 would fit.
        val b = OrdinalCacheBudget(256); val r = row(b)
        for (v in listOf(0, 64, 128)) assertEquals(Added, r.add(v))
        val before = b.currentBytes
        assertEquals(Refused, r.add(192)); assertFalse(r.contains(192))
        assertEquals(setOf(0, 64, 128), values(r)); assertEquals(before, b.currentBytes)
        assertTrue(b.peakBytes <= 256)
        assertEquals(Present, r.add(64))
        assertEquals(Added, r.add(1)); assertEquals(setOf(0, 1, 64, 128), values(r))
    }

    @Test fun replacementChargesBothArraysUntilTheSwapCompletes() {
        val b = OrdinalCacheBudget(400); val r = row(b)
        listOf(0, 64, 128, 192).forEach { assertEquals(Added, r.add(it)) }
        assertEquals(272L, b.peakBytes); assertEquals(192L, b.currentBytes)
        assertEquals(192L, r.retainedBytes); assertEquals(setOf(0, 64, 128, 192), values(r))
    }

    @Test fun releasingRowsReturnsTheirChargeExactlyOnce() {
        val b = OrdinalCacheBudget(400); val first = row(b); val second = row(b)
        assertEquals(Added, first.add(0)); assertEquals(Added, second.add(64))
        val secondBytes = second.retainedBytes
        first.close(); assertEquals(secondBytes, b.currentBytes)
        first.close(); assertEquals(secondBytes, b.currentBytes)
        second.close(); assertEquals(0L, b.currentBytes)
        val fresh = row(b); assertEquals(Added, fresh.add(129)); assertEquals(setOf(129), values(fresh))
    }

    @Test fun insufficientRowHeaderBudgetRefusesWithoutChargingAnything() {
        val b = OrdinalCacheBudget(63)
        assertNull(OrdinalWordRow.create(b)); assertEquals(0L, b.currentBytes); assertEquals(0L, b.peakBytes)
    }

    @Test fun negativeOrdinalsCannotAliasTheEmptySlotSentinel() {
        val b = OrdinalCacheBudget(4096); val r = row(b); val before = b.currentBytes
        assertFailsWith<IllegalArgumentException> { r.add(-1) }
        assertFailsWith<IllegalArgumentException> { r.contains(-1) }
        assertTrue(values(r).isEmpty()); assertEquals(before, b.currentBytes)
    }

    @Test fun closedRowsCannotBeReadOrMutatedAsCompleteIndices() {
        val r = row(OrdinalCacheBudget(4096)); r.add(1); r.close()
        assertFailsWith<IllegalStateException> { r.add(2) }
        assertFailsWith<IllegalStateException> { r.contains(1) }
        assertFailsWith<IllegalStateException> { r.forEach { } }
    }

    @Test fun insertionDuringTheLastVisitCannotSilentlyAcknowledgeASnapshot() {
        val r = row(OrdinalCacheBudget(4096)); r.add(1)
        assertFailsWith<ConcurrentModificationException> { r.forEach { r.add(2) } }
        assertEquals(setOf(1, 2), values(r))
    }

    @Test fun duplicateInsertionDuringIterationIsNotAMutation() {
        val r = row(OrdinalCacheBudget(4096)); r.add(1)
        val actual = ArrayList<Int>(); r.forEach { actual.add(it); assertEquals(Present, r.add(it)) }
        assertEquals(listOf(1), actual)
    }

    @Test fun changingEitherOperandDuringDifferenceRejectsTheSnapshot() {
        for (changeCaller in listOf(false, true)) {
            val b = OrdinalCacheBudget(4096); val e = row(b); val a = row(b)
            e.add(1)
            assertFailsWith<ConcurrentModificationException> {
                e.forEachNotIn(a) { if (changeCaller) a.add(1) else e.add(2) }
            }
            assertTrue(e.contains(1))
        }
    }

    @Test fun repeatedGrowthAgreesWithIndependentMembershipOnManyWordPositions() {
        val r = row(OrdinalCacheBudget(1L shl 20)); val expected = HashSet<Int>()
        val random = java.util.Random(20261124)
        repeat(2048) {
            val v = random.nextInt(500000)
            val fresh = expected.add(v)
            assertEquals(if (fresh) Added else Present, r.add(v))
            assertTrue(r.contains(v))
        }
        assertEquals(expected, values(r)); assertEquals(expected.size, r.entryCount)
    }
}
