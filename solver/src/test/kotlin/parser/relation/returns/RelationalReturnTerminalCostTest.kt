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
import kotlin.test.assertTrue

/** Exact answer and retained-fact resource control for mandatory terminal returns. */
class RelationalReturnTerminalCostTest {
    // Break caught: retaining 128 pure-terminal return slots whose next step reaches one fact.
    // This models shared bodies with distinct return terminals, without Java/Dyck assumptions.
    @Test fun sharedNullableBodyDoesNotRetainEveryMandatoryTerminalReturnSlot() {
        val root = Nonterminal("return-terminal-root")
        val start = RsmState(root, isStart = true).also { root.startState = it }
        val finish = RsmState(root, isFinal = true)
        val child = Nonterminal("return-terminal-body")
        RsmState(child, isStart = true, isFinal = true).also { child.startState = it }
        repeat(128) { i ->
            val slot = RsmState(root)
            start.addEdge(child, slot)
            slot.addEdge(Term("resume$i"), finish)
        }
        fun tags() = BitSet().apply { set(0); set(1) }
        val identity = FiniteRelation.identity(tags())
        val input = object : FiniteDomainInput<Int> {
            override fun domain(vertex: Int) = tags()
            override fun forEachMatching(vertex: Int, terminal: ITerminal,
                                         visit: (Int, FiniteRelation) -> Unit) {
                if (vertex != 0) return
                repeat(128) { i -> if (terminal == Term("resume$i")) visit(1, identity) }
            }
        }
        val parser = Gll.gllWithRelations(start, input, setOf(0), setOf(1))
        val answers = parser.parse().mapValues { it.value.pairs().toSet() }
        assertEquals(mapOf((0 to 1) to setOf(0 to 0, 1 to 1)), answers)
        // Ordinary store: root-start + nullable-body + 128 return slots + root-end = 131.
        // Composing a pure-terminal return can retain only the three semantic endpoints.
        // The upper bound allows implementation freedom, not one exact private layout.
        assertTrue(parser.stats.descriptorKeys <= 8,
            "mandatory return-terminal slots should not become retained descriptor facts: ${parser.stats}")
        println("relational-return-terminal-cost: answers=$answers; stats=${parser.stats}")
    }
}
