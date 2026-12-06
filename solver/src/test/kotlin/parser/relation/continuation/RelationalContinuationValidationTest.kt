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
import kotlin.test.assertFailsWith

class RelationalContinuationValidationTest {
    @Test fun impossibleEmptyTransferStillValidatesItsDeclaredEndpoint() {
        // Break caught: checking only transfer.isEmpty before rejecting a pure-terminal slot
        // silently hides an invalid matching endpoint which ordinary execution rejects.
        val nt = Nonterminal("invalid-empty-target")
        val start = RsmState(nt, isStart = true).also { nt.startState = it }
        start.addEdge(Term("t"), RsmState(nt, isFinal = true))
        val input = object : FiniteDomainInput<Int> {
            override fun domain(vertex: Int): BitSet {
                require(vertex in 0..1) { "unknown input vertex $vertex" }
                return BitSet().apply { set(0) }
            }
            override fun forEachMatching(vertex: Int, terminal: ITerminal,
                                         visit: (Int, FiniteRelation) -> Unit) {
                if (vertex == 0 && terminal == Term("t")) visit(999, FiniteRelation.EMPTY)
            }
        }
        assertFailsWith<IllegalArgumentException> {
            Gll.gllWithRelations(start, input, setOf(0), setOf(1)).parse()
        }
    }
}
