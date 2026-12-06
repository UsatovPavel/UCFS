package parser.relation.contract

import org.junit.jupiter.api.Test
import org.ucfs.input.FiniteDomainInput
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.input.relation.FiniteRelation
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.assertEquals

/** Prepared negative control separating edge-wise existential projection from typed paths. */
class ExistentialPathCounterexampleTest {
    @Test fun individuallyAdmissibleEdgesNeedNotFormATypeConsistentPath() {
        val a = Term("a"); val b = Term("b")
        val nt = Nonterminal("S"); val s = RsmState(nt, isStart = true).also { nt.startState = it }
        val middle = RsmState(nt); s.addEdge(a, middle)
        middle.addEdge(b, RsmState(nt, isFinal = true))
        val wrapper = Nonterminal("root")
        val root = RsmState(wrapper, isStart = true).also {
            wrapper.startState = it; it.addEdge(nt, RsmState(wrapper, isFinal = true))
        }
        val original = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0); addVertex(1); addVertex(2)
            addEdge(0, TerminalInputLabel(a), 1); addEdge(1, TerminalInputLabel(b), 2)
        }
        assertEquals(setOf(0 to 2), Gll.gll(root, original, reachabilityOnly = true).parse()
            .map { it.inputRange!!.from to it.inputRange!!.to }.toSet())
        val product = InputGraph<Pair<Int, Int>, TerminalInputLabel>().apply {
            addStartVertex(0 to 0); addVertex(1 to 0); addVertex(1 to 1); addVertex(2 to 1)
            addEdge(0 to 0, TerminalInputLabel(a), 1 to 0)
            addEdge(1 to 1, TerminalInputLabel(b), 2 to 1)
        }
        assertEquals(emptySet(), Gll.gll(root, product, reachabilityOnly = true).parse())
        val finite = object : FiniteDomainInput<Int> {
            override fun domain(vertex: Int) = BitSet().apply {
                when (vertex) { 0 -> set(0); 1 -> set(0, 2); 2 -> set(1); else -> error("bad vertex") }
            }
            override fun forEachMatching(vertex: Int, terminal: ITerminal, visit: (Int, FiniteRelation) -> Unit) {
                if (vertex == 0 && terminal == a) visit(1, FiniteRelation.identity(BitSet().apply { set(0) }))
                if (vertex == 1 && terminal == b) visit(2, FiniteRelation.identity(BitSet().apply { set(1) }))
            }
        }
        assertEquals(emptyMap(), Gll.gllWithRelations(root, finite, setOf(0), setOf(2)).parse())
    }
}
