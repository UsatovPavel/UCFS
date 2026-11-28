package parser.component

import org.junit.jupiter.api.Test
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.BatchedGll
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IndexedBatchedGllTest {
    @Test
    fun preservesVirtualTerminalLookupInEverySourceBatch() {
        val input = CallLoopInputGraph()
        val normal = Term("normal")
        val site = BitSet().apply { set(7) }
        for ((source, target) in listOf(0 to 1, 2 to 3)) {
            input.addStartVertex(source)
            input.addEdge(source, TerminalInputLabel(normal), target)
            input.addCallLoops(source, true, site)
            input.addCallLoops(target, false, site)
        }
        // These virtual edges do not occur in getEdges(); hiding the index loses the accepted paths.
        assertTrue(input.getEdges(0).all { it.label.terminal == normal })

        val s = Nonterminal("S")
        s.startState = RsmState(s, isStart = true)
        val opened = RsmState(s)
        val moved = RsmState(s)
        s.startState.addEdge(Term("op--7"), opened)
        opened.addEdge(normal, moved)
        moved.addEdge(Term("cp--7"), RsmState(s, isFinal = true))
        val wrapper = Nonterminal("start")
        wrapper.startState = RsmState(wrapper, isStart = true)
        wrapper.startState.addEdge(s, RsmState(wrapper, isFinal = true))
        val expected = setOf(0 to 1, 2 to 3)
        val baseline = Gll.gll(wrapper.startState, input).parse()
            .map { it.inputFrom to it.inputTo }.toSet()
        assertEquals(expected, baseline)

        for (size in listOf(1, 2)) {
            val actual = mutableSetOf<Pair<Int, Int>>()
            BatchedGll.forEachBatch(wrapper.startState, input, size) { roots ->
                actual.addAll(roots.map { it.inputFrom to it.inputTo })
            }
            assertEquals(expected, actual, "batch=$size must preserve indexed virtual edges")
        }
        assertEquals(setOf(0, 2), input.startVertices)
        assertTrue(input.hasCallLoop(0, true, 7))
        assertTrue(input.hasCallLoop(3, false, 7))
    }
}
