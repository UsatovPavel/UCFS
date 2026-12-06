package parser.input

import org.junit.jupiter.api.Test
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.parser.BatchedGll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.*

class CallLoopTerminalSetTest {
    private fun bits(vararg values: Int) = BitSet().apply { values.forEach(::set) }
    private class Counter(var hashes: Int = 0)
    private class Label(val text: String, val counter: Counter) {
        override fun equals(other: Any?) = other is Label && text == other.text
        override fun hashCode(): Int { counter.hashes++; return text.hashCode() }
        override fun toString() = text
    }
    @Test fun aLargeTerminalSetFindsEveryOrdinaryAndVirtualTargetWithBoundedLookupWork() {
        val count = Counter(); fun term(text: String) = Term(Label(text, count))
        val graph = CallLoopInputGraph().apply {
            addCallLoops(1, false, bits(7))
            addEdge(1, TerminalInputLabel(term("cp--07")), 2)
            addEdge(1, TerminalInputLabel(term("cp--07")), 3)
        }
        val matcher = graph.newTerminalSetMatcher()
        repeat(512) { matcher.add(term("cp--$it")) }
        assertTrue(matcher.add(term("cp--07")), "numeric aliases can have different ordinary edges")
        count.hashes = 0
        assertEquals(setOf(1, 2, 3), matcher.targets(1))
        assertTrue(count.hashes < 20, "set lookup used ${count.hashes} terminal hashes")
    }
    @Test fun allVerticesAndDirectionsShareOneSiteDictionaryRegardlessOfConstructionOrder() {
        for (reverse in listOf(false, true)) {
            val graph = CallLoopInputGraph()
            for (vertex in if (reverse) listOf(2, 1) else listOf(1, 2))
                graph.addCallLoops(vertex, false, bits(if (vertex == 1) 7 else 42))
            graph.addCallLoops(3, true, bits(42)); graph.addCallLoops(3, false, bits(7))
            val matcher = graph.newTerminalSetMatcher(); matcher.add(Term("cp--42"))
            assertEquals(emptySet(), matcher.targets(1))
            assertEquals(setOf(2), matcher.targets(2))
            assertEquals(emptySet(), matcher.targets(3))
            val open = graph.newTerminalSetMatcher(); open.add(Term("op--42"))
            assertEquals(setOf(3), open.targets(3))
            val overlap = graph.newTerminalSetMatcher(); overlap.add(Term("cp--7"))
            assertEquals(setOf(1), overlap.targets(1)); assertEquals(setOf(3), overlap.targets(3))
        }
    }
    @Test fun preparseAdjacencyEditsFollowTheExistingPerVertexLookupSemantics() {
        val masked = CallLoopInputGraph().apply {
            addCallLoops(1, true, bits(7)); addEdge(1, TerminalInputLabel(Term("close")), 2)
            getEdges(1).clear()
        }
        assertEquals(setOf(2), masked.getEdgesMatching(1, Term("close")).map { it.targetVertex }.toSet())
        val first = masked.newTerminalSetMatcher(); first.add(Term("close"))
        assertEquals(setOf(2), first.targets(1))
        val ordinary = CallLoopInputGraph().apply {
            addEdge(1, TerminalInputLabel(Term("close")), 2); removeVertex(1); addVertex(1)
        }
        assertFalse(ordinary.preferIndexedLookup(1))
        val second = ordinary.newTerminalSetMatcher(); second.add(Term("close"))
        assertEquals(setOf(2), second.targets(1))
    }
    @Test fun overlappingMasksKeepEverySharedAndUnsharedSiteDistinct() {
        val graph = CallLoopInputGraph().apply {
            addCallLoops(1, false, bits(7, 42)); addCallLoops(2, false, bits(42, 99))
        }
        val shared = graph.newTerminalSetMatcher(); shared.add(Term("cp--042"))
        assertEquals(setOf(1), shared.targets(1)); assertEquals(setOf(2), shared.targets(2))
        val first = graph.newTerminalSetMatcher(); first.add(Term("cp--7"))
        assertEquals(setOf(1), first.targets(1)); assertEquals(emptySet(), first.targets(2))
        val second = graph.newTerminalSetMatcher(); second.add(Term("cp--99"))
        assertEquals(emptySet(), second.targets(1)); assertEquals(setOf(2), second.targets(2))
    }
    @Test fun negativeSiteExceptionsAndLargeLiteralSitesMatchTheSingleTerminalBehavior() {
        val masked = CallLoopInputGraph().apply { addCallLoops(1, false, bits(7)) }
        val negative = masked.newTerminalSetMatcher(); assertTrue(negative.add(Term("cp---1")))
        assertFailsWith<IndexOutOfBoundsException> { masked.getEdgesMatching(1, Term("cp---1")) }
        assertFailsWith<IndexOutOfBoundsException> { negative.targets(1) }
        val ordinary = CallLoopInputGraph().apply {
            addCallLoops(1, true, bits(7))
            addEdge(1, TerminalInputLabel(Term("cp---1")), 2)
            addEdge(1, TerminalInputLabel(Term("cp--2147483647")), 3)
        }
        val both = ordinary.newTerminalSetMatcher()
        both.add(Term("cp---1")); both.add(Term("cp--2147483647"))
        assertEquals(setOf(2, 3), both.targets(1))
    }
    @Test fun aPollutedIndexedBucketKeepsTheScalarWrongTerminalRejection() {
        val terminal = Term("close")
        val graph = CallLoopInputGraph().apply {
            addCallLoops(1, true, bits(7))
            addEdge(1, TerminalInputLabel(terminal), 2)
        }
        // Java callers see a java.util.List and can append before parsing.
        @Suppress("UNCHECKED_CAST")
        val bucket = graph.getEdgesMatching(1, terminal) as MutableList<org.ucfs.input.Edge<Int, TerminalInputLabel>>
        bucket.add(org.ucfs.input.Edge(TerminalInputLabel(Term("wrong")), 3))
        val scalar = org.ucfs.input.DefaultTerminalSetMatcher(graph)
        scalar.add(terminal)
        val oldError = assertFailsWith<IllegalArgumentException> { scalar.targets(1) }
        val grouped = graph.newTerminalSetMatcher(); grouped.add(terminal)
        val newError = assertFailsWith<IllegalArgumentException> { grouped.targets(1) }
        assertEquals("indexed graph returned an edge with the wrong terminal", oldError.message)
        assertEquals(oldError.message, newError.message)
    }
    @Test fun sourceBatchesPreserveTheSetLookupInsteadOfRevertingToScalarQueries() {
        val count = Counter(); val width = 256; val length = 64
        val a = Nonterminal("A"); a.startState = RsmState(a, isStart = true)
        val b = Nonterminal("B"); b.startState = RsmState(b, isStart = true, isFinal = true)
        b.startState.addEdge(Term("n"), b.startState)
        val call = RsmState(a); val end = RsmState(a, isFinal = true)
        a.startState.addEdge(Term("open"), call)
        repeat(width) { site ->
            val returned = RsmState(a); call.addEdge(b, returned)
            returned.addEdge(Term(Label("cp--$site", count)), end)
        }
        val root = Nonterminal("root"); root.startState = RsmState(root, isStart = true)
        root.startState.addEdge(a, RsmState(root, isFinal = true))
        val graph = CallLoopInputGraph().apply {
            addStartVertex(0); addEdge(0, TerminalInputLabel(Term("open")), 1)
            for (vertex in 1..length) {
                addCallLoops(vertex, false, bits(7))
                if (vertex < length) addEdge(vertex, TerminalInputLabel(Term("n")), vertex + 1)
            }
        }
        val settings = mapOf("ucfs.reach.compact" to "true", "ucfs.gll.return-terminal-step" to "true",
            "ucfs.gll.grouped-returns" to "true")
        val old = settings.keys.associateWith { System.getProperty(it) }
        try {
            settings.forEach { (key, value) -> System.setProperty(key, value) }
            val legacy = object : ITerminalIndexedInputGraph<Int, TerminalInputLabel> by graph { }
            val expected = (1..length).mapTo(mutableSetOf()) { 0 to it }
            fun run(input: ITerminalIndexedInputGraph<Int, TerminalInputLabel>): Pair<Set<Pair<Int, Int>>, Int> {
                count.hashes = 0; val output = mutableSetOf<Pair<Int, Int>>()
                BatchedGll.forEachBatch(root.startState, input, 1, true) { roots ->
                    output.addAll(roots.map { it.inputFrom to it.inputTo })
                }
                return output to count.hashes
            }
            val scalar = run(legacy); val grouped = run(graph)
            assertEquals(expected, scalar.first); assertEquals(expected, grouped.first)
            assertTrue(scalar.second > width * length, "scalar control did not exercise point queries")
            assertTrue(grouped.second < width * 12, "activation view lost set lookup: ${grouped.second}")
            println("TerminalSetBatch scalarHashes=${scalar.second} setHashes=${grouped.second} pairs=${expected.size}")
        } finally { old.forEach { (key, value) -> if (value == null) System.clearProperty(key) else System.setProperty(key, value) } }
    }
}
