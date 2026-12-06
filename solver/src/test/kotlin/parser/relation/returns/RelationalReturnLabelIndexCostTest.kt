package parser.relation.returns

import org.junit.jupiter.api.Test
import org.ucfs.input.FiniteDomainTerminalIndex
import org.ucfs.parser.Gll
import org.ucfs.input.relation.FiniteRelation
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Actual literal-answer and exact-lookup regression for indexed GLL pop delivery. */
class RelationalReturnLabelIndexCostTest {
    // Break caught: pop asks all128 mandatory return labels for each of32 endpoints,
    // although the complete input index admits only one return label per endpoint.
    @Test fun indexedPopSkipsAbsentMandatoryReturnLabelsWithoutLosingPairs() {
        val fanout = 128
        val ends = 32
        val root = Nonterminal("return-label-index-root")
        val start = RsmState(root, isStart = true).also { root.startState = it }
        val finish = RsmState(root, isFinal = true)
        val child = Nonterminal("return-label-index-body")
        val body = RsmState(child, isStart = true).also { child.startState = it }
        body.addEdge(Term("body"), RsmState(child, isFinal = true))
        repeat(fanout) { i ->
            val slot = RsmState(root)
            start.addEdge(child, slot)
            slot.addEdge(Term("resume$i"), finish)
        }
        fun tags() = BitSet().apply { set(0); set(1) }
        val identity = FiniteRelation.identity(tags())
        var queries = 0
        val input = object : FiniteDomainTerminalIndex<Int> {
            override fun domain(vertex: Int) = tags()
            override fun preferTerminalEnumeration(vertex: Int, terminalCount: Int) = terminalCount > 1
            override fun forEachTerminal(vertex: Int, visit: (ITerminal) -> Unit) {
                if (vertex == 0) visit(Term("body"))
                else if (vertex in 1..ends) repeat(16) { visit(Term("resume${vertex - 1}")) }
            }
            override fun forEachMatching(vertex: Int, terminal: ITerminal,
                                         visit: (Int, FiniteRelation) -> Unit) {
                queries++
                if (vertex == 0 && terminal == Term("body"))
                    for (end in 1..ends) visit(end, identity)
                if (vertex in 1..ends && terminal == Term("resume${vertex - 1}"))
                    visit(vertex + 1000, identity)
            }
        }
        val targets = (1..ends).map { it + 1000 }.toSet()
        val answers = Gll.gllWithRelations(start, input, setOf(0), targets).parse()
            .mapValues { it.value.pairs().toSet() }
        val expected = targets.associate { (0 to it) to setOf(0 to 0, 1 to 1) }
        assertEquals(expected, answers)
        println("return-label-index exact-queries=$queries")
        assertTrue(queries <= 2 * ends + 4, "absent return labels caused $queries exact queries")
    }

    // Break caught: retiring a partial index drops callers or leaks its quota to a later child.
    @Test fun exhaustedIndexFallsBackCompletelyAndReturnsItsQuota() {
        val fanout = 262145
        val root = Nonterminal("bounded-return-index-root")
        val start = RsmState(root, isStart = true).also { root.startState = it }
        val finish = RsmState(root, isFinal = true)
        fun nullable(name: String) = Nonterminal(name).also {
            it.startState = RsmState(it, isStart = true, isFinal = true)
        }
        val large = nullable("bounded-large")
        val small = nullable("bounded-small")
        repeat(fanout) { i ->
            val slot = RsmState(root).also { it.addEdge(Term("large$i"), finish) }
            start.addEdge(large, slot)
        }
        repeat(128) { i ->
            val slot = RsmState(root).also { it.addEdge(Term("small$i"), finish) }
            start.addEdge(small, slot)
        }
        var queries = 0
        val input = object : FiniteDomainTerminalIndex<Int> {
            override fun domain(vertex: Int) = BitSet().apply { set(0); set(1) }
            override fun preferTerminalEnumeration(vertex: Int, terminalCount: Int) = terminalCount > 1
            override fun forEachTerminal(vertex: Int, visit: (ITerminal) -> Unit) {
                if (vertex == 0) { visit(Term("large0")); visit(Term("small0")) }
            }
            override fun forEachMatching(vertex: Int, terminal: ITerminal,
                                         visit: (Int, FiniteRelation) -> Unit) {
                queries++
                if (vertex == 0 && terminal == Term("large0"))
                    visit(1, FiniteRelation.identity(BitSet().apply { set(0) }))
                if (vertex == 0 && terminal == Term("small0"))
                    visit(2, FiniteRelation.identity(BitSet().apply { set(1) }))
            }
        }
        val answers = Gll.gllWithRelations(start, input, setOf(0), setOf(1, 2)).parse()
            .mapValues { it.value.pairs().toSet() }
        assertEquals(mapOf((0 to 1) to setOf(0 to 0), (0 to 2) to setOf(1 to 1)), answers)
        assertTrue(queries <= fanout + 8, "partial-index retirement lost its budget: $queries lookups")
    }
}
