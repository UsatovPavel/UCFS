package parser

import org.junit.jupiter.api.Test
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.context.Context
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.assertNull
import kotlin.test.assertSame

class FullTerminalIndexTest {
    @Test
    fun firstMatchIsLocalToPhysicalStateAndParse() {
        val n = Nonterminal("A")
        val left = RsmState(n)
        val right = left.copy()
        val end = RsmState(n, isFinal = true)
        val x = Term("x")
        left.addEdge(x, end)
        left.addEdge(x, right)
        right.addEdge(x, left)
        val ctx = Context(left, end, InputGraph<Int, TerminalInputLabel>())
        assertSame(end, ctx.matchTerminal(left, x)?.destinationState)
        assertSame(left, ctx.matchTerminal(right, x)?.destinationState)
        assertNull(ctx.matchTerminal(left, null))
        left.terminalEdgesStorage.removeAt(0)
        ctx.beginParse()
        assertSame(right, ctx.matchTerminal(left, x)?.destinationState)
    }
}
