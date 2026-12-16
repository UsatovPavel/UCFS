package parser

import java.util.BitSet
import kotlin.test.assertEquals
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

class PackedLoopOverlapOrderTest {
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun duplicatePhysicalLoopDoesNotMoveTheVirtualTransition(reachabilityOnly: Boolean) {
        val body = Nonterminal("body")
        val entry = RsmState(body, isStart = true)
        body.startState = entry
        val dead = RsmState(body)
        val productive = dead.copy()
        val accepted = RsmState(body, isFinal = true)
        entry.addEdge(Term("step"), dead)
        entry.addEdge(Term("op--7"), productive)
        dead.addEdge(Term("absent"), accepted)
        productive.addEdge(Term("finish"), accepted)
        assertEquals(dead, productive)

        val wrapper = Nonterminal("wrapper")
        val start = RsmState(wrapper, isStart = true)
        wrapper.startState = start
        start.addEdge(body, RsmState(wrapper, isFinal = true))

        val expanded = InputGraph<Int, TerminalInputLabel>().apply {
            addEdge(0, label("op--7"), 0)
        }
        val packed = CallLoopInputGraph().apply { addCallLoops(0, true, BitSet().apply { set(7) }) }
        val expected = setOf(0 to 1)
        for (graph in listOf(expanded, packed)) {
            graph.addStartVertex(0)
            graph.addVertex(1)
            graph.addEdge(0, label("step"), 0)
            graph.addEdge(0, label("op--7"), 0)
            graph.addEdge(0, label("finish"), 1)
            val pairs = Gll.gll(start, graph, reachabilityOnly).parse()
                .map { it.inputRange!!.from to it.inputRange!!.to }
                .toSet()
            assertEquals(expected, pairs, graph.javaClass.simpleName)
        }
    }

    @Test
    fun publicTerminalLookupKeepsOneResultForIdenticalPhysicalAndVirtualLoops() {
        val terminal = Term("op--7")
        val graph = CallLoopInputGraph().apply {
            addCallLoops(0, true, BitSet().apply { set(7) })
            addEdge(0, TerminalInputLabel(terminal), 0)
        }
        assertEquals(listOf(0), graph.getEdgesMatching(0, terminal).map { it.targetVertex })
        assertEquals(1, graph.getEdges(0).size)
    }

    private fun label(text: String) = TerminalInputLabel(Term(text))
}
