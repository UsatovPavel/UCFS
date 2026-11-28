package parser.recognition

import org.junit.jupiter.api.Test
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.sppf.node.InputRange
import org.ucfs.sppf.node.EmptyType
import org.ucfs.sppf.node.NonterminalType
import org.ucfs.sppf.node.Range
import org.ucfs.sppf.node.RangeSppfNode
import org.ucfs.sppf.node.RangeType
import org.ucfs.sppf.node.RsmRange
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

class CompactRangeRetentionTest {
    private fun retainedValues(node: Any): List<Any?> =
        generateSequence<Class<*>>(node.javaClass) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .filterNot { java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .map { field -> field.isAccessible = true; field.get(node) }
            .toList()

    private data class LegacyKey<VertexType>(
        val inputRange: InputRange<VertexType>?,
        val rsmRange: RsmRange?,
        val type: RangeType,
    )

    @Test
    fun canonicalRangeNodeDoesNotRetainRangeWrapperObjects() {
        val nonterminal = Nonterminal("S")
        val state = RsmState(nonterminal, isStart = true)
        val input = InputRange(100_001, -7)
        val rsm = RsmRange(state, state)
        val node = RangeSppfNode(input, rsm, Range)

        val referenced = retainedValues(node)
        assertFalse(referenced.any { it === input }, "node keeps the InputRange wrapper")
        assertFalse(referenced.any { it === rsm }, "node keeps the RsmRange wrapper")
        assertEquals(input, node.inputRange)
        assertEquals(rsm, node.rsmRange)
        val (copiedInput, copiedRsm, copiedType) = node
        assertEquals(input, copiedInput)
        assertEquals(rsm, copiedRsm)
        assertEquals(Range, copiedType)
        assertEquals(node, node.copy())
    }

    @Test
    fun integerRangeNodeDoesNotRetainBoxedEndpoints() {
        val node = RangeSppfNode(InputRange(1_000_001, -7), null, Range)
        val directlyHeld = retainedValues(node)
        assertFalse(directlyHeld.any { it is Int && it == 1_000_001 }, "boxed input.from is retained")
        assertFalse(directlyHeld.any { it is Int && it == -7 }, "boxed input.to is retained")
        assertEquals(InputRange(1_000_001, -7), node.inputRange)
    }

    @Test
    fun packedIntegerBoundariesKeepEqualityAndConsistentHash() {
        for ((from, to) in listOf(
            Int.MIN_VALUE to Int.MAX_VALUE,
            Int.MAX_VALUE to Int.MIN_VALUE,
            -1 to 0,
            0 to -1,
        )) {
            val input = InputRange<Any?>(from, to)
            val node = RangeSppfNode(input, null, Range)
            assertEquals(input, node.inputRange)
            assertEquals(node.copy().hashCode(), node.hashCode())
            assertEquals(node, RangeSppfNode(InputRange<Any?>(from, to), null, Range))
        }
        val mixed = InputRange<Any?>(Int.MIN_VALUE, "not an integer")
        val mixedNode = RangeSppfNode(mixed, null, Range)
        assertEquals(mixed, mixedNode.inputRange)
        assertEquals(mixedNode.copy().hashCode(), mixedNode.hashCode())
    }

    @Test
    fun nullableInputRangeRemainsDistinctFromNoInputRange() {
        val withNullableEnds = RangeSppfNode(InputRange<Int?>(null, null), null, Range)
        val withoutInput = RangeSppfNode<Int?>(null, null, Range)
        assertNotEquals(withNullableEnds, withoutInput)
        assertEquals(InputRange<Int?>(null, null), withNullableEnds.inputRange)
    }

    @Test
    fun hashAndDeduplicationKeepEqualityContract() {
        val random = Random(917)
        val nonterminal = Nonterminal("S")
        val states = (0 until 4).map { RsmState(nonterminal, numId = it) }
        val newKeys = HashSet<RangeSppfNode<Int?>>()
        val oldKeys = HashSet<LegacyKey<Int?>>()
        repeat(10_000) {
            val input = if (random.nextInt(7) == 0) null else InputRange<Int?>(
                if (random.nextInt(11) == 0) null else random.nextInt(-1_000, 1_001),
                if (random.nextInt(11) == 0) null else random.nextInt(-1_000, 1_001),
            )
            val rsm = if (random.nextInt(7) == 0) null else RsmRange(
                states[random.nextInt(states.size)], states[random.nextInt(states.size)],
            )
            val type: RangeType = when (random.nextInt(3)) {
                0 -> Range
                1 -> EmptyType()
                else -> NonterminalType(states[random.nextInt(states.size)])
            }
            val current = RangeSppfNode(input, rsm, type)
            val legacy = LegacyKey(input, rsm, type)
            assertEquals(current, current.copy())
            assertEquals(current.copy().hashCode(), current.hashCode())
            assertEquals(oldKeys.add(legacy), newKeys.add(current))
            assertEquals(legacy, LegacyKey(current.inputRange, current.rsmRange, current.type))
        }
        assertEquals(oldKeys.size, newKeys.size)
    }
}
