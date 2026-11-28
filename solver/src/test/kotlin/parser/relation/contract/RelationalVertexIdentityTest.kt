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
import kotlin.test.*

/** Original graph vertices use value equality; physical RSM controls use reference identity. */
class RelationalVertexIdentityTest {
    private fun domain() = BitSet().apply { set(0) }
    private fun start(): RsmState {
        val nt = Nonterminal("generic-vertices")
        return RsmState(nt, isStart = true).also { nt.startState = it }
    }

    @Test fun equalVertexObjectsShareStructuralFactsEvenWhenReferencesDiffer() {
        // Break caught: interning original V by reference creates a fact per fresh equal object.
        // RSM identity is deliberately different: its existing collision tests require reference IDs.
        val start = start()
        val end = RsmState(start.nonterminal, isFinal = true)
        start.addEdge(Term("x"), end)
        start.addEdge(Term("y"), end)
        val input = object : FiniteDomainInput<String> {
            override fun domain(vertex: String) = domain()
            override fun forEachMatching(vertex: String, terminal: ITerminal,
                                         visit: (String, FiniteRelation) -> Unit) {
                if (vertex == "a" && terminal in setOf(Term("x"), Term("y"))) {
                    visit(String(charArrayOf('b')), FiniteRelation.identity(domain()))
                }
            }
        }
        val parser = Gll.gllWithRelations(start, input, setOf("a"), setOf("b"))
        val actual = parser.parse().mapValues { it.value.pairs().toSet() }
        assertEquals(mapOf(("a" to "b") to setOf(0 to 0)), actual)
        assertEquals(2, parser.stats.descriptorKeys, "start and one shared final fact")
        assertEquals(2L, parser.stats.processedDeltas)
    }

    @Test fun distinctVerticesWithTheSameHashKeepTheirOwnAnswers() {
        // Break caught: using a vertex hash as its ID merges the literal Aa/BB collision.
        assertEquals("Aa".hashCode(), "BB".hashCode())
        val start = start()
        start.addEdge(Term("x"), RsmState(start.nonterminal, isFinal = true))
        val input = object : FiniteDomainInput<String> {
            override fun domain(vertex: String) = domain()
            override fun forEachMatching(vertex: String, terminal: ITerminal,
                                         visit: (String, FiniteRelation) -> Unit) {
                if (vertex == "root" && terminal == Term("x")) {
                    visit("Aa", FiniteRelation.identity(domain()))
                    visit("BB", FiniteRelation.identity(domain()))
                }
            }
        }
        val parser = Gll.gllWithRelations(start, input, setOf("root"), setOf("Aa", "BB"))
        val actual = parser.parse().mapValues { it.value.pairs().toSet() }
        assertEquals(mapOf(("root" to "Aa") to setOf(0 to 0),
            ("root" to "BB") to setOf(0 to 0)), actual)
        assertEquals(3, parser.stats.descriptorKeys)
    }
}
