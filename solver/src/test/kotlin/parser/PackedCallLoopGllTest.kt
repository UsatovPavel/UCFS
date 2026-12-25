package parser

import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.IInputGraph
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.assertEquals

class PackedCallLoopGllTest {
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun virtualLoopsParticipateInBothGllModes(reachabilityOnly: Boolean) {
        val body = Nonterminal("body")
        val start = RsmState(body, isStart = true)
        body.startState = start
        val afterOpen = RsmState(body)
        val afterNormal = RsmState(body)
        val accepted = RsmState(body, isFinal = true)
        start.addEdge(Term("op--7"), afterOpen)
        afterOpen.addEdge(Term("normal"), afterNormal)
        afterNormal.addEdge(Term("cp--7"), accepted)

        val explicit = InputGraph<Int, TerminalInputLabel>().apply {
            addEdge(0, label("op--7"), 0)
            addEdge(1, label("cp--7"), 1)
        }
        val masked = CallLoopInputGraph().apply {
            addCallLoops(0, true, sites(7))
            addCallLoops(1, false, sites(7))
        }
        for (graph in listOf(explicit, masked)) {
            graph.addStartVertex(0)
            graph.addVertex(1)
            graph.addEdge(0, label("normal"), 1)
            assertEquals(setOf(0 to 1), parse(body, graph, reachabilityOnly), graph.javaClass.simpleName)
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun indexedAndOrdinaryInputsAgreeOnTheFirstTransitionWithTheSameLabel(reachabilityOnly: Boolean) {
        val body = Nonterminal("body")
        val start = RsmState(body, isStart = true)
        body.startState = start
        val first = RsmState(body)
        val second = RsmState(body)
        val accepted = RsmState(body, isFinal = true)
        start.addEdge(Term("op--7"), first)
        start.addEdge(Term("op--7"), second)
        first.addEdge(Term("first"), accepted)
        second.addEdge(Term("second"), accepted)

        val explicit = InputGraph<Int, TerminalInputLabel>().apply {
            addEdge(0, label("op--7"), 0)
        }
        val masked = CallLoopInputGraph().apply {
            addCallLoops(0, true, sites(7))
        }
        for (graph in listOf(explicit, masked)) {
            graph.addStartVertex(0)
            graph.addVertex(1)
            graph.addVertex(2)
            graph.addEdge(0, label("first"), 1)
            graph.addEdge(0, label("second"), 2)
            assertEquals(setOf(0 to 1), parse(body, graph, reachabilityOnly), graph.javaClass.simpleName)
        }

        val explicitWithTerminalLookup = object : ITerminalIndexedInputGraph<Int, TerminalInputLabel>,
            IInputGraph<Int, TerminalInputLabel> by explicit {
            override fun preferIndexedLookup(from: Int) = from == 0

            override fun getEdgesMatching(from: Int, terminal: ITerminal) =
                explicit.getEdges(from).filter { it.label.terminal == terminal }
        }
        assertEquals(setOf(0 to 1), parse(body, explicitWithTerminalLookup, reachabilityOnly))
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun virtualClosingLoopKeepsTheReturnFromAnEmptyCall(reachabilityOnly: Boolean) {
        val empty = Nonterminal("empty")
        empty.startState = RsmState(empty, isStart = true, isFinal = true)
        val body = Nonterminal("body")
        val start = RsmState(body, isStart = true)
        body.startState = start
        val afterCall = RsmState(body)
        val afterClose = RsmState(body)
        val accepted = RsmState(body, isFinal = true)
        start.addEdge(empty, afterCall)
        afterCall.addEdge(Term("cp--7"), afterClose)
        afterClose.addEdge(Term("normal"), accepted)

        val explicit = InputGraph<Int, TerminalInputLabel>().apply {
            addEdge(0, label("cp--7"), 0)
        }
        val masked = CallLoopInputGraph().apply {
            addCallLoops(0, false, sites(7))
        }
        for (graph in listOf(explicit, masked)) {
            graph.addStartVertex(0)
            graph.addVertex(1)
            graph.addEdge(0, label("normal"), 1)
            assertEquals(setOf(0 to 1), parse(body, graph, reachabilityOnly), graph.javaClass.simpleName)
        }
    }

    private fun parse(
        body: Nonterminal, input: IInputGraph<Int, TerminalInputLabel>, reachabilityOnly: Boolean,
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

    private fun sites(site: Int) = BitSet().apply { set(site) }
}
