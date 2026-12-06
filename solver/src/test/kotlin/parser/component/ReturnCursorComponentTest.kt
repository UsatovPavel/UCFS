package parser.component

import kotlin.test.*
import org.junit.jupiter.api.Test
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.ComponentGll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import parser.replay.ReturnCursorTestProgress

class ReturnCursorComponentTest {
    private fun grammar(): RsmState {
        val a = Nonterminal("epoch-A")
        a.startState = RsmState(a, isStart = true, isFinal = true)
        val call = RsmState(a)
        a.startState.addEdge(Term("a"), call)
        call.addEdge(a, RsmState(a, isFinal = true))
        val s = Nonterminal("epoch-S")
        s.startState = RsmState(s, isStart = true)
        val close = RsmState(s)
        s.startState.addEdge(a, close)
        close.addEdge(Term("c"), RsmState(s, isFinal = true))
        val root = Nonterminal("epoch-root")
        root.startState = RsmState(root, isStart = true)
        root.startState.addEdge(s, RsmState(root, isFinal = true))
        return root.startState
    }

    private inline fun withCursorFlags(block: () -> Unit) {
        val flags = listOf("ucfs.reach.compact", "ucfs.reach.endpoint-pops", "ucfs.gll.return-lookahead",
            "ucfs.gll.return-terminal-step", "ucfs.gll.grouped-returns", "ucfs.gll.return-log-cursors")
        val previous = flags.associateWith { System.getProperty(it) }
        try { flags.forEach { System.setProperty(it, "true") }; block() }
        finally { previous.forEach { (key, value) -> if (value == null) System.clearProperty(key) else System.setProperty(key, value) } }
    }

    private fun populate(graph: InputGraph<Int, TerminalInputLabel>) {
        repeat(8) { graph.addStartVertex(it); graph.addEdge(it, TerminalInputLabel(Term("c")), it) }
        repeat(7) { graph.addEdge(it, TerminalInputLabel(Term("a")), it + 1) }
    }

    private fun assertAll36Pairs(pairs: List<Pair<Int, Int>>) {
        assertEquals(36, pairs.size); assertEquals(36, pairs.toSet().size)
        for (a in 0..7) for (b in 0..7) assertEquals(a <= b, (a to b) in pairs, "$a,$b")
    }

    // Reusing a cursor index after each position SCC would lose later A(start,end) roots.
    @Test fun persistentCallersReceiveEveryEndAcrossEightRetiredComponents() = withCursorFlags {
        repeat(2) {
            val input = InputGraph<Int, TerminalInputLabel>().also(::populate)
            val pairs = ArrayList<Pair<Int, Int>>()
            val summary = ReturnCursorTestProgress.expect(true) {
                ComponentGll.forEachPair(grammar(), input) { from, to -> pairs.add(from to to) }
            }
            assertAll36Pairs(pairs)
            assertEquals("component-epochs", summary.mode)
            assertEquals(8L, summary.retiredComponents)
            assertEquals(0L, summary.remainingDeferredEndpoints)
            assertEquals(0L, summary.remainingHandled)
            assertEquals(0L, summary.remainingCompletionEndpoints)
            assertEquals(0, summary.retainedRootRanges)
            assertTrue(summary.deferredReturnsEnabled)
        }
    }

    // A flag alone cannot justify epoch-owned cursors on an uncertified input subclass.
    @Test fun uncertifiedTopologyKeepsOrdinaryGroupedDeliveryWithAllPairs() = withCursorFlags {
        val input = object : InputGraph<Int, TerminalInputLabel>() { }.also(::populate)
        val pairs = ArrayList<Pair<Int, Int>>()
        val summary = ReturnCursorTestProgress.expect(false) {
            ComponentGll.forEachPair(grammar(), input) { from, to -> pairs.add(from to to) }
        }
        assertAll36Pairs(pairs)
        assertEquals("streaming-ordinary", summary.mode)
        assertEquals(0L, summary.retiredComponents)
        assertTrue(summary.remainingCompletionEndpoints > 0)
        assertTrue(summary.deferredReturnsEnabled)
        assertEquals(0, summary.retainedRootRanges)
    }

    @Test fun disabledCursorFlagKeepsOrdinaryDeliveryWithinComponentEpochs() = withCursorFlags {
        System.setProperty("ucfs.gll.return-log-cursors", "false")
        val input = InputGraph<Int, TerminalInputLabel>().also(::populate)
        val pairs = ArrayList<Pair<Int, Int>>()
        val summary = ReturnCursorTestProgress.expect(false) {
            ComponentGll.forEachPair(grammar(), input) { from, to -> pairs.add(from to to) }
        }
        assertAll36Pairs(pairs)
        assertEquals("component-epochs", summary.mode)
        assertTrue(summary.deferredReturnsEnabled)
        assertEquals(0L, summary.remainingDeferredEndpoints)
    }
}
