package parser

import org.junit.jupiter.api.Test
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.assertEquals
import kotlin.test.assertNotSame

class FullQueueEqualStateTest {
    @Test
    fun keepsPendingDescriptorsWithDifferentPhysicalRsmTransitions() {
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
        assertNotSame(dead, productive)

        val wrapper = Nonterminal("wrapper")
        val start = RsmState(wrapper, isStart = true)
        wrapper.startState = start
        start.addEdge(body, RsmState(wrapper, isFinal = true))

        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0)
            addVertex(1)
            addVertex(2)
            addEdge(0, TerminalInputLabel(Term("right")), 1)
            addEdge(0, TerminalInputLabel(Term("left")), 1)
            addEdge(1, TerminalInputLabel(Term("finish")), 2)
        }

        val pairs = Gll.gll(start, graph, reachabilityOnly = false).parse()
            .map { it.inputRange!!.from to it.inputRange!!.to }
            .toSet()
        assertEquals(setOf(0 to 2), pairs)
    }
}
