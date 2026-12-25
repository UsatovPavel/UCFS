package org.ucfs.sppf

import org.junit.jupiter.api.Test
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PackedCallLoopForestTest {
    @Test
    fun virtualLoopsPreserveBothDerivationsAndTheFullForest() {
        val body = Nonterminal("body")
        body.startState = RsmState(body, isStart = true)
        val bodyEnd = RsmState(body, isFinal = true)
        body.startState.addEdge(rule(7), bodyEnd)
        body.startState.addEdge(rule(8), bodyEnd)
        val wrapper = Nonterminal("wrapper")
        val start = RsmState(wrapper, isStart = true)
        wrapper.startState = start
        start.addEdge(body, RsmState(wrapper, isFinal = true))

        val expanded = InputGraph<Int, TerminalInputLabel>().apply {
            for (site in 7..8) {
                addEdge(0, label("op--$site"), 0)
                addEdge(1, label("cp--$site"), 1)
            }
        }
        val packed = CallLoopInputGraph().apply {
            val sites = BitSet().apply { set(7, 9) }
            addCallLoops(0, true, sites)
            addCallLoops(1, false, sites)
        }
        for (graph in listOf(expanded, packed)) {
            graph.addStartVertex(0)
            graph.addEdge(0, label("normal"), 1)
        }

        val roots = Gll.gll(start, expanded).parse()
        assertEquals(setOf(0 to 1), roots.map { it.inputRange!!.from to it.inputRange!!.to }.toSet())
        val expected = snapshotSppf(start, roots, Int::toString) { it.toString() }
        for (terminal in listOf("op--7", "cp--7", "op--8", "cp--8")) {
            assertTrue(expected.nodes.keys.any { "8:terminal${terminal.length}:$terminal" in it }, terminal)
        }

        val actual = snapshotSppf(start, Gll.gll(start, packed).parse(), Int::toString) { it.toString() }
        assertEquals(expected, actual)
    }

    private fun rule(site: Int): Nonterminal {
        val rule = Nonterminal("call$site")
        rule.startState = RsmState(rule, isStart = true)
        val afterOpen = RsmState(rule)
        val afterNormal = RsmState(rule)
        val accepted = RsmState(rule, isFinal = true)
        rule.startState.addEdge(Term("op--$site"), afterOpen)
        afterOpen.addEdge(Term("normal"), afterNormal)
        afterNormal.addEdge(Term("cp--$site"), accepted)
        return rule
    }

    private fun label(text: String) = TerminalInputLabel(Term(text))
}
