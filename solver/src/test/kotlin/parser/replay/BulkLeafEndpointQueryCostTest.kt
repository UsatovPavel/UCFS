package parser.replay

import org.junit.jupiter.api.Test
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.ComponentGll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.*

/** Public-query cost witness: preserve every pair before checking the predeclared hash bound. */
class BulkLeafEndpointQueryCostTest {
    private data class Vertex(val id: Int) {
        override fun hashCode(): Int { hashes++; return id }
        companion object { var hashes = 0L }
    }

    @Test fun overlappingSuffixesDeliverOnlyUnknownLeafEndsWithoutCubicVertexHashing() {
        val n = 256
        val vertices = List(n) { Vertex(it) }
        val input = InputGraph<Vertex, TerminalInputLabel>().apply {
            vertices.forEach(::addStartVertex)
            for (a in 0 until n) for (b in a + 1 until n) {
                addEdge(vertices[a], TerminalInputLabel(Term("a")), vertices[b])
            }
            // Complete potential topology is one SCC. This edge is never consumed.
            addEdge(vertices.last(), TerminalInputLabel(Term("never")), vertices.first())
        }
        val s = Nonterminal("bulk-query-S")
        s.startState = RsmState(s, isStart = true, isFinal = true)
        val call = RsmState(s)
        s.startState.addEdge(Term("a"), call)
        call.addEdge(s, RsmState(s, isFinal = true))
        val root = Nonterminal("bulk-query-root")
        root.startState = RsmState(root, isStart = true)
        root.startState.addEdge(s, RsmState(root, isFinal = true))
        val flags = listOf("ucfs.reach.compact", "ucfs.reach.endpoint-pops", "ucfs.gll.prefix-scc",
            "ucfs.gll.return-lookahead", "ucfs.gll.return-terminal-step", "ucfs.gll.grouped-returns",
            "ucfs.reach.factor-final-keys", "ucfs.reach.factor-empty-keys", "ucfs.gll.accepted-columns",
            "ucfs.gll.bulk-leaf-replay")
        val previous = flags.associateWith { System.getProperty(it) }
        try {
            flags.forEach { System.setProperty(it, "true") }
            Vertex.hashes = 0L
            val pairs = BooleanArray(n * n)
            var count = 0
            val summary = ComponentGll.forEachPair(root.startState, input) { a, b ->
                assertFalse(pairs[a.id * n + b.id], "duplicate ${a.id},${b.id}")
                pairs[a.id * n + b.id] = true
                count++
            }
            val hashes = Vertex.hashes
            assertEquals(32896, count)
            for (a in 0 until n) for (b in 0 until n) assertEquals(a <= b, pairs[a * n + b], "$a,$b")
            assertEquals("component-epochs", summary.mode)
            assertEquals(1L, summary.retiredComponents)
            assertEquals(0, summary.retainedRootRanges)
            assertEquals(0L, summary.remainingHandled)
            assertEquals(0L, summary.remainingCompletionEndpoints)
            println("bulk-query-cost n=$n hashes=$hashes predeclared_limit=${64L*n*n}; $summary")
            assertTrue(hashes <= 64L * n * n,
                "expected bulk known-leaf delivery rather than scalar replay: $hashes vertex hashes")
        } finally {
            previous.forEach { (key, value) -> if (value == null) System.clearProperty(key) else System.setProperty(key, value) }
        }
    }
}
