package parser.relation.continuation

import org.junit.jupiter.api.Test
import org.ucfs.input.FiniteDomainInput
import org.ucfs.parser.Gll
import org.ucfs.input.relation.FiniteRelation
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Literal result and retained-fact resource control for pure-terminal continuation pruning. */
class RelationalContinuationLookaheadCostTest {
    @Test fun impossiblePureTerminalReturnsDoNotBecomeRetainedFacts() {
        // Break caught: retaining every child completion as a return descriptor, including
        // seven positions where the mandatory next terminal cannot consume any relation pair.
        // R -> B x; B -> step. Eight B ends, but only end 1 has a usable x transition.
        val root = Nonterminal("lookahead-root")
        val start = RsmState(root, isStart = true).also { root.startState = it }
        val after = RsmState(root)
        val finish = RsmState(root, isFinal = true)
        val child = Nonterminal("lookahead-child")
        val childStart = RsmState(child, isStart = true).also { child.startState = it }
        val step = Term("step")
        val x = Term("x")
        start.addEdge(child, after)
        after.addEdge(x, finish)
        childStart.addEdge(step, RsmState(child, isFinal = true))
        fun tags(vararg ids: Int) = BitSet().apply { ids.forEach(::set) }
        val identity = FiniteRelation.identity(tags(0, 1))
        val last = FiniteRelation.identity(tags(1))
        val input = object : FiniteDomainInput<Int> {
            override fun domain(vertex: Int): BitSet = if (vertex == 9) tags(1) else tags(0, 1)
            override fun forEachMatching(vertex: Int, terminal: ITerminal,
                                         visit: (Int, FiniteRelation) -> Unit) {
                if (vertex == 0 && terminal == step) for (end in 1..8) visit(end, identity)
                if (vertex == 1 && terminal == x) visit(9, last)
                // A callback alone is insufficient: the transfer must have an actual pair.
                if (vertex == 2 && terminal == x) visit(9, FiniteRelation.EMPTY)
            }
        }
        val parser = Gll.gllWithRelations(start, input, setOf(0), setOf(9))
        val actual = parser.parse().mapValues { it.value.pairs().toSet() }
        assertEquals(mapOf((0 to 9) to setOf(1 to 1)), actual)
        // Hand count with only impossible pure-terminal returns removed:
        // root start + child start + eight child ends + one useful return + root end = 12.
        // The unfiltered structural algorithm keeps another seven impossible returns (=19).
        assertTrue(parser.stats.descriptorKeys <= 12,
            "unproductive pure-terminal continuations should not occupy the known-fact store: ${parser.stats}")
        println("continuation-cost-control: answers=$actual; stats=${parser.stats}")
    }
}
