package parser.storage.interning

import org.junit.jupiter.api.Test
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.sppf.node.InputRange
import org.ucfs.sppf.node.IntermediateType
import org.ucfs.sppf.node.RangeSppfNode
import org.ucfs.sppf.node.RsmRange
import org.ucfs.sppf.node.Range
import org.ucfs.descriptors.OpenAddressingInterner
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Count key comparisons rather than depending on machine-specific timings. */
class StructuredInternerCostTest {
    private class Counter { var comparisons = 0L }
    private class Key(val node: RangeSppfNode<Int>, val counter: Counter) {
        override fun hashCode(): Int = node.hashCode()
        override fun equals(other: Any?): Boolean {
            counter.comparisons++
            return other is Key && node == other.node
        }
    }

    @Test
    fun grammarRangeEndpointsRemainDistinctInSppfKeyHashes() {
        val nt = Nonterminal("S")
        val hashes = (0 until 64).flatMap { from ->
            (0 until 128).map { to ->
                RangeSppfNode(InputRange(0, 1),
                    RsmRange(RsmState(nt, numId = from), RsmState(nt, numId = 1000 + to)), Range).hashCode()
            }
        }.toSet()
        assertTrue(hashes.size > 8000,
            "8192 distinct RSM-range keys collapsed to ${hashes.size} raw hashes")
    }

    @Test
    fun intermediateSlotAndMiddleVertexRemainDistinctInSppfKeyHashes() {
        val nt = Nonterminal("S")
        val bounds = RsmRange(RsmState(nt, numId = 1), RsmState(nt, numId = 2))
        val hashes = (0 until 64).flatMap { slot ->
            (0 until 128).map { middle ->
                RangeSppfNode(InputRange(0, 1), bounds,
                    IntermediateType(RsmState(nt, numId = slot), middle)).hashCode()
            }
        }.toSet()
        assertTrue(hashes.size > 8000,
            "8192 distinct slot/middle keys collapsed to ${hashes.size} raw hashes")
    }

    @Test
    fun structuredSppfHashesDoNotCauseLongLinearProbeClusters() {
        val nt = Nonterminal("S")
        val from = RsmState(nt, numId = 1)
        val to = RsmState(nt, numId = 2)
        val middle = RsmState(nt, numId = 3)
        val counter = Counter()
        val keys = (0 until 64).flatMap { group ->
            (0 until 128).map { position ->
                Key(RangeSppfNode(InputRange(group, group + 1), RsmRange(from, to),
                    IntermediateType(middle, position)), counter)
            }
        }
        assertTrue(keys.map { it.hashCode() }.toSet().size > 8000,
            "This regression must exercise mostly distinct raw hashes, not unavoidable identical-hash collisions")
        val table = OpenAddressingInterner<Key>(16384)
        keys.forEach { assertSame(it, table.intern(it)) }
        val insertionComparisons = counter.comparisons
        assertEquals(keys.size, table.size)
        keys.forEach { assertSame(it, table.intern(Key(it.node.copy(), counter))) }
        println("SPPF structured keys=${keys.size}, insertionComparisons=$insertionComparisons, totalComparisons=${counter.comparisons}")
        assertTrue(insertionComparisons < keys.size * 20L,
            "Distinct structured SPPF keys required $insertionComparisons insertion comparisons")
        assertTrue(counter.comparisons < keys.size * 40L,
            "Canonical lookup required ${counter.comparisons} comparisons")
    }
}
