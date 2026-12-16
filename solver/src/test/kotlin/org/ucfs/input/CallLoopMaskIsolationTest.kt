package org.ucfs.input

import org.junit.jupiter.api.Test
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class CallLoopMaskIsolationTest {
    @Test
    fun updatesOneVertexWithoutMutatingSharedOrExportedMasks() {
        val graph = CallLoopInputGraph()
        val original = BitSet().apply {
            set(2)
            set(258)
        }
        graph.addCallLoops(10, true, original)
        graph.addCallLoops(11, true, original)
        original.clear()

        val exported = graph.callSites(10, true)
        exported.set(47)
        assertFalse(graph.hasCallLoop(10, true, 47))
        graph.addCallLoops(10, true, BitSet().apply { set(47) })

        assertEquals(listOf(2, 47, 258), graph.callSites(10, true).stream().toArray().toList())
        assertEquals(listOf(2, 258), graph.callSites(11, true).stream().toArray().toList())
        assertFalse(graph.hasCallLoop(10, false, 2))
    }

    @Test
    fun deliversARealAndVirtualSelfLoopWithTheSameLabelOnlyOnce() {
        val graph = CallLoopInputGraph()
        val opening = Term("op--2")
        val closing = Term("cp--2")
        graph.addEdge(10, TerminalInputLabel(opening), 10)
        graph.addEdge(10, TerminalInputLabel(opening), 20)
        graph.addCallLoops(10, true, BitSet().apply { set(2) })
        graph.addCallLoops(10, false, BitSet().apply { set(2) })

        assertEquals(listOf(10, 20), graph.getEdgesMatching(10, opening).map { it.targetVertex })
        assertEquals(listOf(10), graph.getEdgesMatching(10, closing).map { it.targetVertex })
    }

    @Test
    fun keepsAnOrdinaryTerminalWithANegativeCallSiteSpelling() {
        val graph = CallLoopInputGraph()
        val literal = Term("op---1")
        graph.addEdge(10, TerminalInputLabel(literal), 20)
        graph.addCallLoops(10, true, BitSet().apply { set(2) })

        assertEquals(listOf(20), graph.getEdgesMatching(10, literal).map { it.targetVertex })
    }
}
