package org.ucfs.input

import org.junit.jupiter.api.Test
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.assertEquals

class CallLoopAdjacencyMutationTest {
    @Test
    fun terminalLookupSeesAnInPlaceChangeToAnOutgoingEdge() {
        val graph = CallLoopInputGraph()
        val terminal = Term("normal")
        val label = TerminalInputLabel(terminal)
        graph.addCallLoops(10, true, BitSet().apply { set(2) })
        graph.addEdge(10, label, 20)
        assertEquals(listOf(20), graph.getEdgesMatching(10, terminal).map { it.targetVertex })

        graph.getEdges(10)[0] = Edge(label, 30)

        assertEquals(listOf(30), graph.getEdgesMatching(10, terminal).map { it.targetVertex })
    }

    @Test
    fun terminalLookupSeesAnAdjacencyListReplacedInThePublicMap() {
        val graph = CallLoopInputGraph()
        val terminal = Term("normal")
        val label = TerminalInputLabel(terminal)
        graph.addCallLoops(10, true, BitSet().apply { set(2) })
        graph.addEdge(10, label, 20)
        assertEquals(listOf(20), graph.getEdgesMatching(10, terminal).map { it.targetVertex })

        graph.edges[10] = mutableListOf(Edge(label, 30))

        assertEquals(listOf(30), graph.getEdgesMatching(10, terminal).map { it.targetVertex })
    }

    @Test
    fun terminalLookupAgreesWithPhysicalAdjacencyAfterRemovingAndAddingAVertex() {
        val graph = CallLoopInputGraph()
        val terminal = Term("normal")
        val label = TerminalInputLabel(terminal)
        graph.addVertex(10)
        graph.addVertex(20)
        graph.addEdge(10, label, 20)

        graph.removeVertex(10)
        graph.addCallLoops(10, true, BitSet().apply { set(3) })

        assertEquals(listOf(20), graph.getEdges(10).map { it.targetVertex })
        assertEquals(listOf(20), graph.getEdgesMatching(10, terminal).map { it.targetVertex })
    }
}
