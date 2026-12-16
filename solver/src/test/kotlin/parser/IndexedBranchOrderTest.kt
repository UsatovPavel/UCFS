package parser

import org.junit.jupiter.api.Test
import org.ucfs.input.IInputGraph
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.assertEquals

class IndexedBranchOrderTest {
    @Test
    fun terminalLookupPreservesInputOrderWhenEqualDestinationStatesHaveDifferentEdges() {
        val body = Nonterminal("body")
        val entry = RsmState(body, isStart = true)
        body.startState = entry
        val dead = RsmState(body)
        val productive = dead.copy()
        val accepted = RsmState(body, isFinal = true)
        entry.addEdge(Term("left"), dead)
        entry.addEdge(Term("right"), productive)
        dead.addEdge(Term("absent"), accepted)
        productive.addEdge(Term("finish"), accepted)
        assertEquals(dead, productive)

        val wrapper = Nonterminal("wrapper")
        val start = RsmState(wrapper, isStart = true)
        wrapper.startState = start
        start.addEdge(body, RsmState(wrapper, isFinal = true))

        val physical = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0)
            addVertex(1)
            addVertex(2)
            addEdge(0, TerminalInputLabel(Term("right")), 1)
            addEdge(0, TerminalInputLabel(Term("left")), 1)
            addEdge(1, TerminalInputLabel(Term("finish")), 2)
        }
        val indexed = object : ITerminalIndexedInputGraph<Int, TerminalInputLabel>,
            IInputGraph<Int, TerminalInputLabel> by physical {
            override fun preferIndexedLookup(from: Int) = from == 0

            override fun getEdgesMatching(from: Int, terminal: ITerminal) =
                physical.getEdges(from).filter { it.label.terminal == terminal }
        }

        for (graph in listOf(physical, indexed)) {
            val pairs = Gll.gll(start, graph, reachabilityOnly = true).parse()
                .map { it.inputRange!!.from to it.inputRange!!.to }
                .toSet()
            assertEquals(setOf(0 to 2), pairs, graph.javaClass.name)
        }
    }
}
