package parser.input

import org.junit.jupiter.api.Test
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.Edge
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.BatchedGll
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SingleTerminalLookupTest {
    private class Counter(var comparisons: Int = 0)
    private class Name(val text: String, val counter: Counter) {
        override fun equals(other: Any?): Boolean {
            counter.comparisons++
            return other is Name && text == other.text
        }
        override fun hashCode() = text.hashCode()
        override fun toString() = text
    }
    private fun term(name: String, count: Counter) = Term(Name(name, count))
    private fun grammar(count: Counter): RsmState {
        val a = Nonterminal("A"); a.startState = RsmState(a, isStart = true)
        val b = Nonterminal("B"); b.startState = RsmState(b, isStart = true, isFinal = true)
        val call = RsmState(a); val returned = RsmState(a)
        a.startState.addEdge(term("open", count), call)
        call.addEdge(b, returned)
        returned.addEdge(term("close", count), RsmState(a, isFinal = true))
        val root = Nonterminal("root"); root.startState = RsmState(root, isStart = true)
        root.startState.addEdge(a, RsmState(root, isFinal = true))
        return root.startState
    }
    private fun input(count: Counter, sources: List<Int>) = CallLoopInputGraph().apply {
        sources.forEach { addStartVertex(it); addEdge(it, TerminalInputLabel(term("open", count)), 1) }
        repeat(5000) { addEdge(1, TerminalInputLabel(term("noise$it", count)), 2) }
        addEdge(1, TerminalInputLabel(term("close", count)), 2)
        addEdge(1, TerminalInputLabel(term("close", count)), 3)
    }
    private fun <T> compactStep(enabled: Boolean = true, body: () -> T): T {
        val settings = mapOf("ucfs.reach.compact" to "true",
            "ucfs.gll.return-terminal-step" to enabled.toString(), "ucfs.gll.return-lookahead" to "false")
        val old = settings.keys.associateWith { System.getProperty(it) }
        try { settings.forEach { (key, value) -> System.setProperty(key, value) }; return body() }
        finally { old.forEach { (key, value) -> if (value == null) System.clearProperty(key) else System.setProperty(key, value) } }
    }
    @Test fun aSingleTerminalDoesNotCompareEveryOrdinaryOutgoingLabel() = compactStep {
        val count = Counter(); val start = grammar(count); val graph = input(count, listOf(0))
        assertFalse(graph.preferIndexedLookup(1), "the general preference remains an ordinary scan")
        count.comparisons = 0
        assertEquals(setOf(0 to 2, 0 to 3), Gll.gll(start, graph, true).parse().map { it.inputFrom to it.inputTo }.toSet())
        println("SingleTerminalLookup direct comparisons=${count.comparisons} pairs=2")
        assertTrue(count.comparisons < 20, "single lookup compared ${count.comparisons} values")
    }
    @Test fun sourceActivationViewsPreserveEfficientSingleTerminalLookup() = compactStep {
        val count = Counter(); val start = grammar(count); val graph = input(count, listOf(0, 10))
        count.comparisons = 0
        val pairs = mutableSetOf<Pair<Int, Int>>()
        BatchedGll.forEachBatch(start, graph, 1, true) { roots ->
            pairs.addAll(roots.map { it.inputFrom to it.inputTo })
        }
        assertEquals(setOf(0 to 2, 0 to 3, 10 to 2, 10 to 3), pairs)
        println("SingleTerminalLookup batched comparisons=${count.comparisons} pairs=4")
        assertTrue(count.comparisons < 40, "batched lookup compared ${count.comparisons} values")
    }
    @Test fun ordinaryFallbackDoesNotInvokeAnUnrequestedInputIndex() = compactStep {
        val count = Counter(); val start = grammar(count); val graph = input(count, listOf(0))
        val legacy = object : ITerminalIndexedInputGraph<Int, TerminalInputLabel> by graph {
            override fun getEdgesMatching(from: Int, terminal: ITerminal): List<Edge<Int, TerminalInputLabel>> =
                error("legacy ordinary-only vertex does not request indexed lookup")
        }
        count.comparisons = 0
        assertEquals(setOf(0 to 2, 0 to 3), Gll.gll(start, legacy, true).parse().map { it.inputFrom to it.inputTo }.toSet())
        assertTrue(count.comparisons < 20, "ordinary fallback compared ${count.comparisons} values")
    }
    @Test fun ordinaryAdjacencyEditsBeforeParsingAreVisibleWithAndWithoutTheStep() {
        for (mutation in listOf("clear-list", "replace-map", "remove-and-add-vertex")) {
            for (enabled in listOf(false, true)) for (batched in listOf(false, true)) compactStep(enabled) {
                val count = Counter(); val start = grammar(count); val graph = input(count, listOf(0))
                val expected = when (mutation) {
                    "clear-list" -> { graph.getEdges(1).clear(); emptySet<Pair<Int, Int>>() }
                    "replace-map" -> {
                        graph.edges[1] = mutableListOf(Edge(TerminalInputLabel(term("close", count)), 3))
                        setOf(0 to 3)
                    }
                    else -> { graph.removeVertex(1); graph.addVertex(1); setOf(0 to 2, 0 to 3) }
                }
                val pairs = mutableSetOf<Pair<Int, Int>>()
                if (batched) BatchedGll.forEachBatch(start, graph, 1, true) { roots ->
                    pairs.addAll(roots.map { it.inputFrom to it.inputTo })
                } else pairs.addAll(Gll.gll(start, graph, true).parse().map { it.inputFrom to it.inputTo })
                assertEquals(expected, pairs, "mutation=$mutation step=$enabled batched=$batched")
            }
        }
    }
}
