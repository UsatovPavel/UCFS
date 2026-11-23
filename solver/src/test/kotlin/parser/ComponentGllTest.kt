package parser

import org.junit.jupiter.api.Test
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.ComponentGll
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.*

class ComponentGllTest {
    private fun language(): RsmState {
        val a = Nonterminal("epoch-A")
        a.startState = RsmState(a, isStart = true, isFinal = true)
        a.startState.addEdge(Term("a"), a.startState)
        val root = Nonterminal("epoch-root")
        root.startState = RsmState(root, isStart = true)
        root.startState.addEdge(a, RsmState(root, isFinal = true))
        return root.startState
    }

    private fun input() = InputGraph<Int, TerminalInputLabel>().apply {
        addStartVertex(0); addStartVertex(1)
        addEdge(0, TerminalInputLabel(Term("a")), 1)
        addEdge(0, TerminalInputLabel(Term("a")), 1)
        addEdge(1, TerminalInputLabel(Term("a")), 2)
        addEdge(2, TerminalInputLabel(Term("b")), 3)
    }

    // Retaining roots or suppressing epsilon/duplicate-path dedup breaks this contract.
    @Test fun streamsAllLiteralPairsWithoutRetainingRootRanges() {
        val emitted = ArrayList<Pair<Int, Int>>()
        val summary = ComponentGll.forEachPair(language(), input()) { a, b -> emitted.add(a to b) }
        assertEquals(setOf(0 to 0, 0 to 1, 0 to 2, 1 to 1, 1 to 2), emitted.toSet())
        assertEquals(5, emitted.size)
        assertEquals(5L, summary.emittedPairs)
        assertEquals(0, summary.retainedRootRanges, "streaming must not retain an expanded root set")
    }

    @Test fun preservesExactlyTheSelectedEndpointRelation() {
        val emitted = ArrayList<Pair<Int, Int>>()
        val summary = ComponentGll.forEachPair(language(), input(), setOf(2)) { a, b -> emitted.add(a to b) }
        assertEquals(setOf(0 to 2, 1 to 2), emitted.toSet())
        assertEquals(2L, summary.emittedPairs)
        assertEquals(0, summary.retainedRootRanges)
    }

    @Test fun ordinaryParseStillRetainsItsCompleteRootResult() {
        val roots = Gll.gll(language(), input(), true).parse()
        assertEquals(setOf(0 to 0, 0 to 1, 0 to 2, 1 to 1, 1 to 2),
            roots.map { it.inputFrom to it.inputTo }.toSet())
        assertEquals(5, roots.size)
    }
}
