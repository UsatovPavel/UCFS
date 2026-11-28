package parser.component

import org.junit.jupiter.api.Test
import org.ucfs.input.*
import org.ucfs.parser.component.PositionSccOrder
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.*

class PositionSccOrderTest {
    private val a = TerminalInputLabel(Term("a"))

    @Test fun includesUnregisteredEdgeMapKeysAndTargetsAndOrdersCycleBeforeSuccessor() {
        val input = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(9)
            addEdge(9, a, 17); addEdge(17, a, 9); addEdge(17, a, 500)
        }
        val order = assertNotNull(PositionSccOrder.prepare(input))
        assertEquals(2, order.componentCount)
        assertEquals(2, order.largestComponent)
        assertEquals(order.componentOf(9), order.componentOf(17))
        assertTrue(order.componentOf(500) > order.componentOf(9))
    }

    @Test fun doesNotAssumeOrdinaryAdjacencyIsCompleteForAnUnknownSubclass() {
        val hidden = object : InputGraph<Int, TerminalInputLabel>(), ITerminalIndexedInputGraph<Int, TerminalInputLabel> {
            override fun preferIndexedLookup(from: Int) = true
            override fun getEdgesMatching(from: Int, terminal: org.ucfs.rsm.symbol.ITerminal) =
                if (from == 1) listOf(Edge(a, 0)) else emptyList()
        }.apply { addStartVertex(0); addEdge(0, a, 1) }
        assertNull(PositionSccOrder.prepare(hidden), "hidden backward edge must not be retired using ordinary adjacency")
    }

    @Test fun knownCallSelfLoopsDoNotHideCrossComponentEdges() {
        val input = CallLoopInputGraph().apply {
            addStartVertex(3); addEdge(3, a, 8)
            addCallLoops(8, true, BitSet().apply { set(100000) })
        }
        val order = assertNotNull(PositionSccOrder.prepare(input))
        assertEquals(2, order.componentCount)
        assertTrue(order.componentOf(3) < order.componentOf(8))
    }

    private data class Collision(val name: String) { override fun hashCode() = 0 }
    @Test fun nullAndCollidingVerticesKeepTheirDistinctPositions() {
        val x = Collision("x"); val y = Collision("y")
        val input = InputGraph<Collision?, TerminalInputLabel>().apply {
            addStartVertex(null); addEdge(null, a, x); addEdge(x, a, y)
        }
        val order = assertNotNull(PositionSccOrder.prepare(input))
        assertEquals(3, order.componentCount)
        assertTrue(order.componentOf(null) < order.componentOf(x))
        assertTrue(order.componentOf(x) < order.componentOf(y))
    }

    @Test fun isolatedDeclaredVertexIsNotLost() {
        val input = InputGraph<Int, TerminalInputLabel>().apply { addVertex(42) }
        val order = assertNotNull(PositionSccOrder.prepare(input))
        assertEquals(1, order.componentCount)
        assertEquals(0, order.componentOf(42))
    }

    @Test fun longChainDoesNotUseRecursiveDfs() {
        val input = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0)
            repeat(50000) { addEdge(it, a, it + 1) }
        }
        val order = assertNotNull(PositionSccOrder.prepare(input))
        assertEquals(50001, order.componentCount)
        assertEquals(1, order.largestComponent)
        assertTrue(order.componentOf(0) < order.componentOf(50000))
    }
}
