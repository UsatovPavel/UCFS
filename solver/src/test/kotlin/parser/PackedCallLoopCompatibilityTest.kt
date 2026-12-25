package parser

import org.junit.jupiter.api.Test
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

class PackedCallLoopCompatibilityTest {
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun virtualMaskHasOnlyTheCanonicalTerminalByDefault(reachabilityOnly: Boolean) {
        val body = Nonterminal("body")
        val entry = RsmState(body, isStart = true)
        body.startState = entry
        val afterOpen = RsmState(body)
        val accepted = RsmState(body, isFinal = true)
        entry.addEdge(Term("op--07"), afterOpen)
        afterOpen.addEdge(Term("finish"), accepted)

        val expanded = graphWithExplicitLoops(7)
        val packed = graphWithPackedLoops(7)
        val expected = emptySet<Pair<Int, Int>>()
        assertEquals(expected, parse(body, expanded, reachabilityOnly))
        assertEquals(expected, parse(body, packed, reachabilityOnly))
    }

    @Test
    fun virtualLoopsUseSiteOrderWhenGrammarOrderDisagrees() {
        val body = branch("op--8", "op--7")
        assertEquals(setOf(0 to 1), parse(body, graphWithExplicitLoops(7, 8), reachabilityOnly = true))
        assertEquals(setOf(0 to 1), parse(body, graphWithPackedLoops(7, 8), reachabilityOnly = true))
    }

    @Test
    fun virtualLoopsPrecedeThePhysicalSuccessorsOfAnExpandedPort() {
        val body = branch("step", "op--7")
        val expanded = graphWithExplicitLoops(7).apply { addEdge(0, label("step"), 0) }
        val packed = graphWithPackedLoops(7).apply { addEdge(0, label("step"), 0) }
        assertEquals(setOf(0 to 1), parse(body, expanded, reachabilityOnly = true))
        assertEquals(setOf(0 to 1), parse(body, packed, reachabilityOnly = true))
    }

    @Test
    fun virtualMaskCanUseNumericSpellingForAnAliasAwareClient() {
        val graph = CallLoopInputGraph(allowNumericAliases = true)
        graph.addCallLoops(0, true, BitSet().apply { set(7) })
        assertEquals(listOf(0), graph.getEdgesMatching(0, Term("op--07")).map { it.targetVertex })
    }

    private fun branch(deadTerminal: String, productiveTerminal: String): Nonterminal {
        val body = Nonterminal("body")
        val entry = RsmState(body, isStart = true)
        body.startState = entry
        val dead = RsmState(body)
        val productive = dead.copy()
        val accepted = RsmState(body, isFinal = true)
        entry.addEdge(Term(deadTerminal), dead)
        entry.addEdge(Term(productiveTerminal), productive)
        dead.addEdge(Term("absent"), accepted)
        productive.addEdge(Term("finish"), accepted)
        return body
    }

    private fun graphWithExplicitLoops(vararg sites: Int) = InputGraph<Int, TerminalInputLabel>().apply {
        addStartVertex(0)
        addVertex(1)
        for (site in sites) addEdge(0, label("op--$site"), 0)
        addEdge(0, label("finish"), 1)
    }

    private fun graphWithPackedLoops(vararg sites: Int) = CallLoopInputGraph().apply {
        addStartVertex(0)
        addVertex(1)
        addCallLoops(0, true, BitSet().apply { sites.forEach { set(it) } })
        addEdge(0, label("finish"), 1)
    }

    private fun parse(
        body: Nonterminal, input: InputGraph<Int, TerminalInputLabel>, reachabilityOnly: Boolean,
    ): Set<Pair<Int, Int>> {
        val wrapper = Nonterminal("wrapper")
        val start = RsmState(wrapper, isStart = true)
        wrapper.startState = start
        start.addEdge(body, RsmState(wrapper, isFinal = true))
        return Gll.gll(start, input, reachabilityOnly).parse()
            .map { it.inputRange!!.from to it.inputRange!!.to }
            .toSet()
    }

    private fun label(text: String) = TerminalInputLabel(Term(text))
}
