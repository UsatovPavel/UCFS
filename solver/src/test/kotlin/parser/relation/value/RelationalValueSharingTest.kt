package parser.relation.value

import org.junit.jupiter.api.Test
import org.ucfs.input.FiniteDomainInput
import org.ucfs.parser.Gll
import org.ucfs.input.relation.FiniteRelation
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNotSame

class RelationalValueSharingTest {
    private fun tags(vararg values: Int) = BitSet().apply { values.forEach(::set) }
    private fun relation(from: Int, to: Int) = FiniteRelation.Builder().apply { addRow(from, tags(to)) }.build()
    private fun root(body: RsmState): RsmState {
        val wrapper = Nonterminal("sharing-root")
        return RsmState(wrapper, isStart = true).also {
            wrapper.startState = it
            it.addEdge(body.nonterminal, RsmState(wrapper, isFinal = true))
        }
    }
    private fun identityCount(values: Collection<FiniteRelation>): Int =
        Collections.newSetFromMap(IdentityHashMap<FiniteRelation, Boolean>()).apply { addAll(values) }.size

    @Test fun thousandsOfStructuralFactsShareOneImmutableIdentityValue() {
        val nt = Nonterminal("sharing-chain")
        val body = RsmState(nt, isStart = true, isFinal = true).also { nt.startState = it }
        val afterN = RsmState(nt)
        body.addEdge(Term("n"), afterN)
        afterN.addEdge(nt, RsmState(nt, isFinal = true))
        val input = object : FiniteDomainInput<Int> {
            override fun domain(vertex: Int) = tags(0)
            override fun forEachMatching(vertex: Int, terminal: ITerminal, visit: (Int, FiniteRelation) -> Unit) {
                if (terminal == Term("n") && vertex < 60)
                    visit(vertex + 1, FiniteRelation.identity(tags(0)))
            }
        }
        val sources = setOf(0, 20, 40)
        val parser = Gll.gllWithRelations(root(body), input, sources, (0..60).toSet())
        val result = parser.parse()
        val expected = sources.flatMap { from -> (from..60).map { from to it } }.toSet()
        assertEquals(expected, result.keys)
        assertTrue(result.values.all { it.pairs().toSet() == setOf(0 to 0) })
        assertTrue(parser.stats.descriptorKeys > 1_000, "must exercise many persistent facts")
        assertEquals(1, identityCount(result.values), "equal immutable answers must reuse one physical value")
        result.values.first().domain().clear()
        assertTrue(result.values.all { it.contains(0, 0) }, "a returned domain copy must not mutate shared answers")
        assertEquals(1, parser.relationValuePoolStats.retainedEntries)
        assertEquals(1L, parser.relationValuePoolStats.retainedPayloadWords)
        assertTrue(parser.relationValuePoolStats.hits > parser.stats.descriptorKeys)
        val second = parser.parse()
        assertEquals(expected, second.keys)
        assertEquals(1L, parser.relationValuePoolStats.misses, "a new parse owns a fresh bounded pool")
        assertNotSame(result.values.first(), second.values.first(), "no global relation pool survives the parse")
    }

    @Test fun equalOffDiagonalValuesShareWithoutForgettingTheTagCorrelation() {
        val nt = Nonterminal("sharing-offdiagonal")
        val body = RsmState(nt, isStart = true).also { nt.startState = it }
        body.addEdge(Term("x"), RsmState(nt, isFinal = true))
        val input = object : FiniteDomainInput<Int> {
            override fun domain(vertex: Int) = if (vertex == 0) tags(0) else tags(1)
            override fun forEachMatching(vertex: Int, terminal: ITerminal, visit: (Int, FiniteRelation) -> Unit) {
                if (vertex == 0 && terminal == Term("x")) {
                    visit(1, relation(0, 1)); visit(2, relation(0, 1))
                }
            }
        }
        val result = Gll.gllWithRelations(root(body), input, setOf(0), setOf(1, 2)).parse()
        assertEquals(setOf(0 to 1, 0 to 2), result.keys)
        assertTrue(result.values.all { it.pairs().toSet() == setOf(0 to 1) })
        assertEquals(1, identityCount(result.values), "correlated non-diagonal values also remain immutable and shareable")
    }
}
