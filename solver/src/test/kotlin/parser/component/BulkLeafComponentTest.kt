package parser.component

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import org.junit.jupiter.api.Test
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.ComponentGll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.*

/** Complete selected output across epochs, independent queries, and inactive-policy fallback. */
class BulkLeafComponentTest {
    private fun grammar(): RsmState {
        val a = Nonterminal("bulk-epoch-A")
        a.startState = RsmState(a, isStart = true, isFinal = true)
        val call = RsmState(a)
        a.startState.addEdge(Term("a"), call); call.addEdge(a, RsmState(a, isFinal = true))
        val s = Nonterminal("bulk-epoch-S")
        s.startState = RsmState(s, isStart = true)
        val close = RsmState(s)
        s.startState.addEdge(a, close); close.addEdge(Term("c"), RsmState(s, isFinal = true))
        val root = Nonterminal("bulk-epoch-root")
        root.startState = RsmState(root, isStart = true)
        root.startState.addEdge(s, RsmState(root, isFinal = true))
        return root.startState
    }

    private fun populate(graph: InputGraph<Int, TerminalInputLabel>) {
        repeat(8) { graph.addStartVertex(it); graph.addEdge(it, TerminalInputLabel(Term("c")), it) }
        repeat(7) { graph.addEdge(it, TerminalInputLabel(Term("a")), it + 1) }
    }

    private fun assert36(pairs: List<Pair<Int, Int>>) {
        assertEquals(36, pairs.size); assertEquals(36, pairs.toSet().size)
        for (a in 0..7) for (b in 0..7) assertEquals(a <= b, (a to b) in pairs, "$a,$b")
    }

    private fun withFlags(block: () -> Unit) {
        val flags = listOf("ucfs.reach.compact", "ucfs.reach.endpoint-pops", "ucfs.gll.return-lookahead",
            "ucfs.gll.return-terminal-step", "ucfs.gll.grouped-returns", "ucfs.gll.return-log-cursors",
            "ucfs.gll.bulk-leaf-replay", "ucfs.gll.progress")
        val budget = "ucfs.gll.bulk-leaf-budget-bytes"
        val old = (flags + budget).associateWith { System.getProperty(it) }
        try { flags.forEach { System.setProperty(it, "true") }; System.clearProperty(budget); block() }
        finally { old.forEach { (k, v) -> if (v == null) System.clearProperty(k) else System.setProperty(k, v) } }
    }

    private fun actualMode(enabled: Boolean, action: () -> ComponentGll.Summary): ComponentGll.Summary {
        val previous = System.err; val bytes = ByteArrayOutputStream(); val capture = PrintStream(bytes)
        try {
            System.setErr(capture)
            val summary = action(); capture.flush()
            val lines = bytes.toString("UTF-8").lineSequence()
                .filter { it.startsWith("#UCFS-GLL-bulk-leaf-replay:") }.toList()
            assertTrue(lines.isNotEmpty(), "actual installed bulk policy missing")
            assertTrue(lines.all { it.contains("enabled=$enabled;") }, lines.toString())
            return summary
        } finally { System.setErr(previous); capture.flush(); previous.print(bytes.toString("UTF-8")); capture.close() }
    }

    @Test fun everyRawPairSurvivesEightRetiredEpochsAndIndependentQueries() = withFlags {
        repeat(2) {
            val graph = InputGraph<Int, TerminalInputLabel>().also(::populate)
            val pairs = ArrayList<Pair<Int, Int>>()
            val summary = actualMode(true) { ComponentGll.forEachPair(grammar(), graph) { a, b -> pairs.add(a to b) } }
            assert36(pairs); assertEquals("component-epochs", summary.mode); assertEquals(8L, summary.retiredComponents)
            assertEquals(0L, summary.remainingHandled); assertEquals(0L, summary.remainingCompletionEndpoints)
            assertEquals(0L, summary.remainingDeferredEndpoints); assertEquals(0, summary.retainedRootRanges)
        }
    }

    @Test fun unknownTopologyRetainsOrdinaryReplayAndDoesNotReadInactiveBudgetOptions() = withFlags {
        System.setProperty("ucfs.gll.bulk-leaf-budget-bytes", "not-a-number")
        val graph = object : InputGraph<Int, TerminalInputLabel>() { }.also(::populate)
        val pairs = ArrayList<Pair<Int, Int>>()
        val summary = actualMode(false) { ComponentGll.forEachPair(grammar(), graph) { a, b -> pairs.add(a to b) } }
        assert36(pairs); assertEquals("streaming-ordinary", summary.mode); assertEquals(0L, summary.retiredComponents)
    }

    @Test fun disabledBulkFlagKeepsOriginalReplayWithinComponentEpochs() = withFlags {
        System.setProperty("ucfs.gll.bulk-leaf-replay", "false")
        System.setProperty("ucfs.gll.bulk-leaf-budget-bytes", "not-a-number")
        val graph = InputGraph<Int, TerminalInputLabel>().also(::populate)
        val pairs = ArrayList<Pair<Int, Int>>()
        val summary = actualMode(false) { ComponentGll.forEachPair(grammar(), graph) { a, b -> pairs.add(a to b) } }
        assert36(pairs); assertEquals("component-epochs", summary.mode); assertEquals(8L, summary.retiredComponents)
    }
}
