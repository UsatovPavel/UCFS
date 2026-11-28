package parser.relation.contract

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
import kotlin.test.assertFailsWith

/** Additional prepared contracts; outside active source sets, not compiled or run. */
class RelationalGllContractsTest {
    private fun tags(vararg values: Int) = BitSet().apply { values.forEach(::set) }
    private fun relation(from: Int, to: Int) = FiniteRelation.Builder().apply { addRow(from, tags(to)) }.build()
    private data class Arc(val from: Int, val label: String, val to: Int, val value: FiniteRelation)
    private class Input(val arcs: List<Arc>, val domains: List<BitSet>) : FiniteDomainInput<Int> {
        override fun domain(vertex: Int) = domains[vertex].clone() as BitSet
        override fun forEachMatching(vertex: Int, terminal: ITerminal, visit: (Int, FiniteRelation) -> Unit) {
            arcs.filter { it.from == vertex && Term(it.label) == terminal }.forEach { visit(it.to, it.value) }
        }
    }
    private fun start(name: String) = Nonterminal(name).let { nt ->
        RsmState(nt, isStart = true).also { nt.startState = it }
    }
    private fun root(box: RsmState) = start("root").also {
        it.addEdge(box.nonterminal, RsmState(it.nonterminal, isFinal = true))
    }

    @Test fun twoRsmEdgesWithTheSameTerminalMustBothBeExplored() {
        val s = start("S")
        val a = RsmState(s.nonterminal); val b = RsmState(s.nonterminal)
        s.addEdge(Term("x"), a); s.addEdge(Term("x"), b)
        a.addEdge(Term("a"), RsmState(s.nonterminal, isFinal = true))
        b.addEdge(Term("b"), RsmState(s.nonterminal, isFinal = true))
        val input = Input(listOf(Arc(0, "x", 1, relation(0, 0)),
            Arc(1, "a", 2, relation(0, 0)), Arc(1, "b", 3, relation(0, 0))), List(4) { tags(0) })
        val result = Gll.gllWithRelations(root(s), input, setOf(0), setOf(2, 3)).parse()
        assertEquals(mapOf((0 to 2) to setOf(0 to 0), (0 to 3) to setOf(0 to 0)),
            result.mapValues { it.value.pairs().toSet() })
    }

    @Test fun targetsLimitAnswersWithoutRemovingIntermediateVertices() {
        val s = start("S"); val middle = RsmState(s.nonterminal)
        s.addEdge(Term("a"), middle); middle.addEdge(Term("b"), RsmState(s.nonterminal, isFinal = true))
        val input = Input(listOf(Arc(0, "a", 1, relation(0, 1)), Arc(1, "b", 2, relation(1, 0))),
            listOf(tags(0), tags(1), tags(0)))
        assertEquals(mapOf((0 to 2) to setOf(0 to 0)),
            Gll.gllWithRelations(root(s), input, setOf(0), setOf(2)).parse().mapValues { it.value.pairs().toSet() })
        assertEquals(emptyMap(), Gll.gllWithRelations(root(s), input, setOf(0), emptySet()).parse())
    }

    @Test fun aTransferOutsideItsDeclaredEndpointDomainIsRejected() {
        val s = start("S"); s.addEdge(Term("a"), RsmState(s.nonterminal, isFinal = true))
        for (bad in listOf(relation(1, 0), relation(0, 1))) {
            val input = Input(listOf(Arc(0, "a", 1, bad)), listOf(tags(0), tags(0)))
            assertFailsWith<IllegalArgumentException> {
                Gll.gllWithRelations(root(s), input, setOf(0), setOf(1)).parse()
            }
        }
    }

    @Test fun aNegativeRelationRowIsAnInputError() {
        assertFailsWith<IllegalArgumentException> { FiniteRelation.Builder().addRow(-1, tags(0)) }
    }
}
