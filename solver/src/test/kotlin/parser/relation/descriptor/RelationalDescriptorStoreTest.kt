package parser.relation.descriptor

import org.junit.jupiter.api.Test
import org.ucfs.parser.relation.RelationalDescriptorStore
import org.ucfs.input.relation.FiniteRelation
import java.util.BitSet
import kotlin.test.*

/** Literal regression controls for exact pairs, stable keys, growth and pending FIFO. */
class RelationalDescriptorStoreTest {
    private fun pairs(vararg values: Pair<Int, Int>): FiniteRelation =
        FiniteRelation.Builder().apply {
            for ((from, to) in values) addRow(from, BitSet().apply { set(to) })
        }.build()

    @Test fun oneQueuedFactCoalescesExactPairsWithoutInventingCrossPairs() {
        // Break caught: overwriting pending, duplicating queue entries, or replacing a relation
        // by independent domains loses a pair or invents (0,3)/(2,1).
        val store = RelationalDescriptorStore(initialIndexCapacity = 4, chunkShift = 2)
        store.offer(0, 0, 0, pairs(0 to 1))
        store.offer(0, 0, 0, pairs(2 to 3))
        store.offer(0, 0, 0, pairs(0 to 1))
        assertEquals(1, store.size)
        assertEquals(1, store.pendingCount)
        val delta = assertNotNull(store.poll())
        assertEquals(Triple(0, 0, 0), Triple(delta.invocation, delta.state, delta.position))
        assertEquals(setOf(0 to 1, 2 to 3), delta.relation.pairs().toSet())
        assertNull(store.poll())
    }

    @Test fun processedFactCanBeQueuedAgainOnlyForPreviouslyUnseenPairs() {
        // Break caught: keeping the queued flag after poll suppresses recursive/late updates;
        // forgetting known after poll repeats old pairs indefinitely.
        val store = RelationalDescriptorStore(initialIndexCapacity = 4, chunkShift = 2)
        store.offer(1, 2, 3, pairs(0 to 1))
        assertEquals(setOf(0 to 1), assertNotNull(store.poll()).relation.pairs().toSet())
        store.offer(9, 8, 7, pairs(4 to 5))
        store.offer(1, 2, 3, pairs(0 to 1, 2 to 3))
        store.offer(1, 2, 3, pairs(2 to 3))
        assertEquals(2, store.size)
        assertEquals(2, store.pendingCount)
        val first = assertNotNull(store.poll())
        assertEquals(Triple(9, 8, 7), Triple(first.invocation, first.state, first.position))
        assertEquals(setOf(4 to 5), first.relation.pairs().toSet())
        val second = assertNotNull(store.poll())
        assertEquals(Triple(1, 2, 3), Triple(second.invocation, second.state, second.position))
        assertEquals(setOf(2 to 3), second.relation.pairs().toSet())
        assertNull(store.poll())
        store.offer(1, 2, 3, pairs(0 to 1, 2 to 3))
        assertNull(store.poll())
    }

    @Test fun everyKeyComponentSurvivesRepeatedRehashAndChunkBoundaries() {
        // Break caught: truncated/packed component collisions or moving stable IDs during growth
        // merges distinct facts, loses queued deltas, or associates an old fact with a new key.
        val store = RelationalDescriptorStore(initialIndexCapacity = 4, chunkShift = 2,
            indexChunkShift = 2)
        val keys = (0 until 96).flatMap { n ->
            listOf(Triple(n, 123, 456), Triple(123, n, 456), Triple(123, 456, n))
        } + listOf(Triple(Int.MAX_VALUE, 0, 0), Triple(0, Int.MAX_VALUE, 0),
            Triple(0, 0, Int.MAX_VALUE))
        for ((index, key) in keys.withIndex()) {
            store.offer(key.first, key.second, key.third, pairs(index to index + 1))
        }
        assertEquals(291, store.size)
        for ((index, key) in keys.withIndex()) {
            val delta = assertNotNull(store.poll())
            assertEquals(key, Triple(delta.invocation, delta.state, delta.position))
            assertEquals(setOf(index to index + 1), delta.relation.pairs().toSet())
        }
        assertNull(store.poll())
        for ((index, key) in keys.withIndex()) {
            store.offer(key.first, key.second, key.third, pairs(index to index + 1))
        }
        assertNull(store.poll(), "all pre-growth known pairs remain known after growth and drain")
        assertEquals(291, store.size)
    }

    @Test fun aProcessedHeadCanReturnBehindAnAlreadyQueuedSibling() {
        // Break caught: a stale per-record next pointer or incorrect head/tail reset loses the
        // sibling, creates a queue cycle, or executes the old head before the older sibling.
        val store = RelationalDescriptorStore(initialIndexCapacity = 4, chunkShift = 2)
        store.offer(1, 1, 1, pairs(0 to 1))
        store.offer(2, 2, 2, pairs(4 to 5))
        assertEquals(1, assertNotNull(store.poll()).invocation)
        store.offer(1, 1, 1, pairs(2 to 3))
        assertEquals(2, store.pendingCount)
        val sibling = assertNotNull(store.poll())
        assertEquals(2, sibling.invocation)
        assertEquals(setOf(4 to 5), sibling.relation.pairs().toSet())
        val headAgain = assertNotNull(store.poll())
        assertEquals(1, headAgain.invocation)
        assertEquals(setOf(2 to 3), headAgain.relation.pairs().toSet())
        assertNull(store.poll())
        assertEquals(0, store.pendingCount)
    }

    @Test fun emptyProposalsNeverCreateFactsOrQueuedWork() {
        // Break caught: reserving a record before checking an empty proposal creates phantom facts.
        val store = RelationalDescriptorStore(initialIndexCapacity = 4, chunkShift = 2)
        store.offer(0, 0, 0, FiniteRelation.EMPTY)
        assertEquals(0, store.size)
        assertEquals(0, store.pendingCount)
        assertNull(store.poll())
        store.offer(0, 0, 0, pairs(0 to 0))
        store.offer(0, 0, 0, FiniteRelation.EMPTY)
        assertEquals(setOf(0 to 0), assertNotNull(store.poll()).relation.pairs().toSet())
        assertNull(store.poll())
    }
}
