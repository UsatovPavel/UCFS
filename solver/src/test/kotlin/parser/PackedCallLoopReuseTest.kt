package parser

import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.assertEquals

class PackedCallLoopReuseTest {
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun repeatedParseSeesTransitionsAddedBetweenCalls(reachabilityOnly: Boolean) {
        val explicit = InputGraph<Int, TerminalInputLabel>().apply {
            for (vertex in 0..1) {
                addVertex(vertex)
                addEdge(vertex, TerminalInputLabel(Term("op--8")), vertex)
            }
        }
        val packed = CallLoopInputGraph().apply {
            val sites = BitSet().apply { set(8) }
            for (vertex in 0..1) addCallLoops(vertex, true, sites)
        }
        val expected = if (reachabilityOnly) setOf(0 to 0) else setOf(1 to 1)
        assertEquals(expected, parseAfterGrammarEdit(explicit, reachabilityOnly), "explicit graph")
        assertEquals(expected, parseAfterGrammarEdit(packed, reachabilityOnly), "packed graph")
    }

    private fun parseAfterGrammarEdit(
        graph: InputGraph<Int, TerminalInputLabel>, reachabilityOnly: Boolean,
    ): Set<Pair<Int, Int>> {
        val rule = Nonterminal("body")
        val bodyStart = RsmState(rule, isStart = true)
        rule.startState = bodyStart
        val dead = RsmState(rule)
        val accepted = RsmState(rule, isFinal = true)
        bodyStart.addEdge(Term("op--7"), dead)
        val wrapper = Nonterminal("wrapper")
        val start = RsmState(wrapper, isStart = true)
        wrapper.startState = start
        start.addEdge(rule, RsmState(wrapper, isFinal = true))

        graph.addStartVertex(0)
        val parser = Gll.gll(start, graph, reachabilityOnly)
        assertEquals(emptySet(), parser.parse())
        bodyStart.addEdge(Term("op--8"), accepted)
        if (!reachabilityOnly) graph.addStartVertex(1)
        return parser.parse().map { it.inputRange!!.from to it.inputRange!!.to }.toSet()
    }
}
