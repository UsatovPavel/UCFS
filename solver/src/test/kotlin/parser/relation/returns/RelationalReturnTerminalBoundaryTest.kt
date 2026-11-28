package parser.relation.returns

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

/** Return-path compatibility with non-reentrant finite inputs. */
class RelationalReturnTerminalBoundaryTest {
    private data class Arc(val from: Int, val label: ITerminal, val to: Int, val value: FiniteRelation)
    private val expected = mapOf((0 to 2) to setOf(0 to 0), (0 to 4) to setOf(1 to 1))

    private fun solve(rejectNested: Boolean): Map<Pair<Int, Int>, Set<Pair<Int, Int>>> {
        fun tags(vararg ids: Int) = BitSet().apply { ids.forEach(::set) }
        val zero = FiniteRelation.identity(tags(0))
        val one = FiniteRelation.identity(tags(1))
        val a = Term("a")
        val b = Term("b")
        val arcs = listOf(Arc(0, a, 1, zero), Arc(0, a, 3, one),
            Arc(1, b, 2, zero), Arc(3, b, 4, one))
        val nt = Nonterminal("non-reentrant-input")
        val start = RsmState(nt, isStart = true).also { nt.startState = it }
        val middle = RsmState(nt)
        val returned = RsmState(nt)
        val body = Nonterminal("return-boundary-nullable")
        body.startState = RsmState(body, isStart = true, isFinal = true)
        start.addEdge(body, returned)
        returned.addEdge(a, middle)
        middle.addEdge(b, RsmState(nt, isFinal = true))
        val input = object : FiniteDomainInput<Int> {
            private var active = false
            private var cursor: Iterator<Arc> = emptyList<Arc>().iterator()
            override fun domain(vertex: Int): BitSet = when (vertex) {
                0 -> tags(0, 1)
                1, 2 -> tags(0)
                3, 4 -> tags(1)
                else -> error("unknown vertex $vertex")
            }
            override fun forEachMatching(vertex: Int, terminal: ITerminal,
                                         visit: (Int, FiniteRelation) -> Unit) {
                if (rejectNested) check(!active) { "matching cursor already in use" }
                active = true
                // One reusable cursor is valid for sequential enumerations of this fixed graph.
                // Without a guard, a nested lookup overwrites it and can silently lose an arc.
                cursor = arcs.filter { it.from == vertex && it.label == terminal }.iterator()
                try {
                    while (cursor.hasNext()) {
                        val arc = cursor.next()
                        visit(arc.to, arc.value)
                    }
                } finally {
                    active = false
                }
            }
        }
        return Gll.gllWithRelations(start, input, setOf(0), setOf(2, 4)).parse()
            .mapValues { it.value.pairs().toSet() }
    }

    @Test fun fusedReturnKeepsGuardedSequentialMatching() {
        // Break caught: lookahead invoked before the enclosing terminal callback returns.
        assertEquals(expected, solve(rejectNested = true))
    }

    @Test fun fusedReturnKeepsBothReusableCursorArcsAndTheirDistinctTagPairs() {
        // Break caught: nested enumeration consumes/replaces the outer cursor and loses (0,4).
        assertEquals(expected, solve(rejectNested = false))
    }
}
