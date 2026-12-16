package parser

import org.junit.jupiter.api.Test
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.context.Context
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FullReturnCacheTest {
    @Test
    fun cachesBothOutcomesAndClearsThemBeforeAnotherParse() {
        var reads = 0
        val graph = object : InputGraph<Int, TerminalInputLabel>() {
            override fun getEdges(from: Int) = super.getEdges(from).also { reads++ }
        }
        val state = RsmState(Nonterminal("A"))
        val other = state.copy()
        val end = RsmState(state.nonterminal, isFinal = true)
        state.addEdge(Term("x"), end)
        other.addEdge(Term("y"), end)
        val ctx = Context(state, end, graph)
        graph.addEdge(0, TerminalInputLabel(Term("x")), 1)
        repeat(5) {
            assertTrue(ctx.canContinue(state, 0))
            assertFalse(ctx.canContinue(other, 0))
            assertFalse(ctx.canContinue(state, 1))
        }
        assertEquals(3, reads)
        graph.addEdge(1, TerminalInputLabel(Term("x")), 0)
        ctx.beginParse()
        assertTrue(ctx.canContinue(state, 1))
        assertEquals(4, reads)
    }
}
