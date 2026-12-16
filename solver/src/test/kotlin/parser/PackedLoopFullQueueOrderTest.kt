package parser

import java.util.BitSet
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term

class PackedLoopFullQueueOrderTest {
    @Test
    fun keepsTheOriginalPhysicalLoopPositionAsWellAsTheExpandedVirtualLoop() {
        val body = Nonterminal("body")
        val entry = RsmState(body, isStart = true)
        body.startState = entry
        val afterStep = RsmState(body)
        val afterOpen = RsmState(body)
        val dead = RsmState(body)
        val productive = dead.copy()
        val end = RsmState(body, isFinal = true)
        entry.addEdge(Term("step"), afterStep)
        entry.addEdge(Term("op--7"), afterOpen)
        afterStep.addEdge(Term("a"), dead)
        afterOpen.addEdge(Term("b"), productive)
        productive.addEdge(Term("finish"), end)
        assertEquals(dead, productive)

        val wrapper = Nonterminal("wrapper")
        val start = RsmState(wrapper, isStart = true)
        wrapper.startState = start
        start.addEdge(body, RsmState(wrapper, isFinal = true))

        val expanded = InputGraph<Int, TerminalInputLabel>().apply { addEdge(0, label("op--7"), 0) }
        val packed = CallLoopInputGraph().apply { addCallLoops(0, true, BitSet().apply { set(7) }) }
        val expected = setOf(0 to 1)
        for (graph in listOf(expanded, packed)) {
            graph.addStartVertex(0)
            graph.addVertex(1)
            for (loop in listOf("step", "op--7", "a", "b")) graph.addEdge(0, label(loop), 0)
            graph.addEdge(0, label("finish"), 1)
            val pairs = Gll.gll(start, graph, reachabilityOnly = false).parse()
                .map { it.inputRange!!.from to it.inputRange!!.to }
                .toSet()
            assertEquals(expected, pairs, graph.javaClass.simpleName)
        }
    }

    private fun label(text: String) = TerminalInputLabel(Term(text))
}
