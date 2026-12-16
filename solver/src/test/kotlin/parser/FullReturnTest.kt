package parser

import org.junit.jupiter.api.Test
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FullReturnTest {
    @Test
    fun keepsEpsilonAndVirtualContinuationsButRejectsMissingTerminals() {
        val root = Nonterminal("root")
        val n = Nonterminal("nullable")
        n.startState = RsmState(n, isStart = true, isFinal = true)
        val start = RsmState(root, isStart = true)
        root.startState = start
        val end = RsmState(root, isFinal = true)
        val after = RsmState(root)
        val dead = RsmState(root)
        val input = CallLoopInputGraph()
        input.addStartVertex(0)
        input.addCallLoops(0, false, BitSet().apply { set(42) })
        start.addEdge(n, after)
        after.addEdge(Term("cp--42"), end)
        dead.addEdge(Term("cp--41"), end)
        val gll = Gll.gll(start, input)
        assertTrue(gll.ctx.canContinue(start, 0))
        assertTrue(gll.ctx.canContinue(end, 0))
        assertTrue(gll.ctx.canContinue(after, 0))
        assertFalse(gll.ctx.canContinue(dead, 0))
        assertFalse(gll.ctx.canContinue(RsmState(root), 0))
        val wrapper = Nonterminal("wrapper")
        val entry = RsmState(wrapper, isStart = true)
        wrapper.startState = entry
        entry.addEdge(root, RsmState(wrapper, isFinal = true))
        assertEquals(setOf(0 to 0), Gll.gll(entry, input).parse().map {
            it.inputRange!!.from to it.inputRange!!.to
        }.toSet())
    }
}
