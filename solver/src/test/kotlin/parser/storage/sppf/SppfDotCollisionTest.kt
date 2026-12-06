package parser.storage.sppf

import org.junit.jupiter.api.Test
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.sppf.getSppfDot
import org.ucfs.sppf.node.InputRange
import org.ucfs.sppf.node.NonterminalType
import org.ucfs.sppf.node.Range
import org.ucfs.sppf.node.RangeSppfNode
import org.ucfs.sppf.node.RsmRange
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SppfDotCollisionTest {
    private data class Vertex(val id: Int) {
        override fun hashCode(): Int = 0
        override fun toString(): String = "v$id"
    }

    @Test
    fun equalHashesDoNotEraseDistinctNodesOrProduceDanglingDotEdges() {
        val state = RsmState(Nonterminal("S"))
        val range = RsmRange(state, state)
        val left = RangeSppfNode(InputRange(Vertex(0), Vertex(1)), range, Range)
        val right = RangeSppfNode(InputRange(Vertex(2), Vertex(3)), range, Range)
        assertNotEquals(left, right)
        assertEquals(left.hashCode(), right.hashCode())
        val root = RangeSppfNode(InputRange(Vertex(0), Vertex(3)), range, NonterminalType(state))
        root.children.add(left)
        root.children.add(right)
        val dot = getSppfDot(root, "collision")
        assertTrue(dot.contains("input: [v0, v1]"), dot)
        assertTrue(dot.contains("input: [v2, v3]"), dot)
        assertFalse(dot.contains("_null"), dot)
    }
}
