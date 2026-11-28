package parser.component

import org.junit.jupiter.api.Test
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.input.Edge
import org.ucfs.input.CallLoopInputGraph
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

    // The chain's exact 1,225 answers must survive; obsolete histories must not.
    @Test fun chainRetiresClosedPositionFactsAndPopsWhilePreservingEveryRoot() {
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            repeat(49) { addStartVertex(it) }
            repeat(48) { addEdge(it, TerminalInputLabel(Term("a")), it + 1) }
        }
        val actual = HashSet<Pair<Int, Int>>()
        val summary = ComponentGll.forEachPair(language(), graph) { a, b -> assertTrue(actual.add(a to b)) }
        assertEquals(1225, actual.size)
        for (a in 0..48) for (b in 0..48) assertEquals(b >= a, a to b in actual, "$a,$b")
        assertTrue(summary.peakHandled in 1..392, "closed components retained ${summary.peakHandled} handled facts")
        assertTrue(summary.peakCompletionEndpoints in 1..196, "closed pops retained ${summary.peakCompletionEndpoints} endpoints")
        assertEquals(49L, summary.retiredComponents)
        assertEquals(0L, summary.remainingHandled)
        assertEquals(0L, summary.remainingCompletionEndpoints)
        assertEquals(0, summary.retainedRootRanges)
        println("literal-chain49: $summary")
    }

    @Test fun nestedLanguageKeepsOldCallerContinuationsAcrossClosedComponents() {
        val s = Nonterminal("epoch-nested-S")
        s.startState = RsmState(s, isStart = true)
        val afterA = RsmState(s); val afterS = RsmState(s); val end = RsmState(s, isFinal = true)
        s.startState.addEdge(Term("a"), afterA)
        afterA.addEdge(s, afterS); afterS.addEdge(Term("b"), end)
        s.startState.addEdge(Term("c"), end)
        val wrapper = Nonterminal("epoch-nested-root")
        wrapper.startState = RsmState(wrapper, isStart = true)
        wrapper.startState.addEdge(s, RsmState(wrapper, isFinal = true))
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0); addStartVertex(2)
            listOf("a", "a", "c", "b", "b").forEachIndexed { i, t -> addEdge(i, TerminalInputLabel(Term(t)), i + 1) }
        }
        val actual = HashSet<Pair<Int, Int>>()
        ComponentGll.forEachPair(wrapper.startState, graph) { a, b -> assertTrue(actual.add(a to b)) }
        assertEquals(setOf(0 to 5, 2 to 3), actual)
    }

    private fun <T> modes(enabled: Boolean, action: () -> T): T {
        val names = listOf("ucfs.reach.compact", "ucfs.reach.endpoint-pops",
            "ucfs.gll.return-lookahead", "ucfs.gll.return-terminal-step", "ucfs.gll.grouped-returns",
            "ucfs.gll.prefix-scc", "ucfs.gll.share-completion-ends", "ucfs.reach.factor-final-keys",
            "ucfs.reach.factor-empty-keys", "ucfs.gll.accepted-columns")
        val old = names.associateWith { System.getProperty(it) }
        try {
            names.forEach { System.setProperty(it, enabled.toString()) }
            return action()
        } finally {
            old.forEach { (k, v) -> if (v == null) System.clearProperty(k) else System.setProperty(k, v) }
        }
    }

    @Test fun groupedTerminalsDrainBeforeRetirementAndKeepFutureCallerMatchers() = modes(true) {
        val a = Nonterminal("epoch-group-A")
        a.startState = RsmState(a, isStart = true, isFinal = true)
        a.startState.addEdge(Term("a"), a.startState)
        val s = Nonterminal("epoch-group-S")
        s.startState = RsmState(s, isStart = true)
        val b = RsmState(s); val c = RsmState(s); val end = RsmState(s, isFinal = true)
        s.startState.addEdge(a, b); s.startState.addEdge(a, c)
        b.addEdge(Term("b"), end); c.addEdge(Term("c"), end)
        val root = Nonterminal("epoch-group-root")
        root.startState = RsmState(root, isStart = true)
        root.startState.addEdge(s, RsmState(root, isFinal = true))
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0); addStartVertex(1)
            addEdge(0, TerminalInputLabel(Term("a")), 1)
            addEdge(1, TerminalInputLabel(Term("b")), 2)
            addEdge(1, TerminalInputLabel(Term("c")), 3)
            addEdge(1, TerminalInputLabel(Term("a")), 4)
            addEdge(4, TerminalInputLabel(Term("b")), 5)
        }
        val actual = HashSet<Pair<Int, Int>>()
        val summary = ComponentGll.forEachPair(root.startState, graph) { x, y -> assertTrue(actual.add(x to y)) }
        assertEquals(setOf(0 to 2, 0 to 3, 0 to 5, 1 to 2, 1 to 3, 1 to 5), actual)
        assertTrue(summary.deferredReturnsEnabled)
        assertEquals("component-epochs", summary.mode)
        assertEquals(0L, summary.remainingHandled)
        assertEquals(0L, summary.remainingCompletionEndpoints)
        assertEquals(0L, summary.remainingDeferredEndpoints)
    }

    @Test fun nullableMutualRecursionReachesTheWholeLocalFixedPoint() = modes(true) {
        val a = Nonterminal("epoch-mutual-A"); val b = Nonterminal("epoch-mutual-B")
        a.startState = RsmState(a, isStart = true, isFinal = true)
        b.startState = RsmState(b, isStart = true, isFinal = true)
        a.startState.addEdge(b, a.startState)
        b.startState.addEdge(a, b.startState)
        b.startState.addEdge(Term("a"), b.startState)
        val root = Nonterminal("epoch-mutual-root")
        root.startState = RsmState(root, isStart = true)
        root.startState.addEdge(a, RsmState(root, isFinal = true))
        val actual = HashSet<Pair<Int, Int>>()
        ComponentGll.forEachPair(root.startState, input()) { x, y -> assertTrue(actual.add(x to y)) }
        assertEquals(setOf(0 to 0, 0 to 1, 0 to 2, 1 to 1, 1 to 2), actual)
    }

    @Test fun unknownHiddenBackwardEdgeUsesFifoAndPreservesBothEnds() {
        val graph = object : InputGraph<Int, TerminalInputLabel>(), ITerminalIndexedInputGraph<Int, TerminalInputLabel> {
            override fun preferIndexedLookup(from: Int) = true
            override fun getEdgesMatching(from: Int, terminal: org.ucfs.rsm.symbol.ITerminal) =
                if (terminal == Term("a")) listOf(Edge(TerminalInputLabel(terminal), 1 - from)) else emptyList()
        }.apply { addStartVertex(0); addEdge(0, TerminalInputLabel(Term("a")), 1) }
        val actual = HashSet<Pair<Int, Int>>()
        val summary = ComponentGll.forEachPair(language(), graph) { x, y -> assertTrue(actual.add(x to y)) }
        assertEquals(setOf(0 to 0, 0 to 1), actual)
        assertEquals("streaming-ordinary", summary.mode)
        assertEquals(0L, summary.retiredComponents)
        assertTrue(summary.remainingHandled > 0)
    }

    @Test fun callbackFailureDoesNotLeakAnEpochIntoTheNextOneShotQuery() {
        class Stop : RuntimeException()
        val graph = input(); val grammar = language()
        assertFailsWith<Stop> { ComponentGll.forEachPair(grammar, graph) { _, _ -> throw Stop() } }
        val result = HashSet<Pair<Int, Int>>()
        ComponentGll.forEachPair(grammar, graph) { x, y -> result.add(x to y) }
        assertEquals(setOf(0 to 0, 0 to 1, 0 to 2, 1 to 1, 1 to 2), result)
    }

    @Test fun callbackMayRunAnIndependentNestedQuery() {
        var nested = false; var nestedCount = 0
        val actual = HashSet<Pair<Int, Int>>()
        ComponentGll.forEachPair(language(), input()) { x, y ->
            assertTrue(actual.add(x to y))
            if (!nested) {
                nested = true
                ComponentGll.forEachPair(language(), input()) { _, _ -> nestedCount++ }
            }
        }
        assertEquals(5, nestedCount)
        assertEquals(setOf(0 to 0, 0 to 1, 0 to 2, 1 to 1, 1 to 2), actual)
    }

    @Test fun selectedSourcesDoNotChangeStoredStartsOrDropVirtualCallLoops() = modes(true) {
        val s = Nonterminal("epoch-source-S")
        s.startState = RsmState(s, isStart = true)
        val p = RsmState(s); val q = RsmState(s); val end = RsmState(s, isFinal = true)
        s.startState.addEdge(Term("op--42"), p)
        p.addEdge(Term("a"), q); q.addEdge(Term("cp--42"), end)
        val root = Nonterminal("epoch-source-root")
        root.startState = RsmState(root, isStart = true)
        root.startState.addEdge(s, RsmState(root, isFinal = true))
        val graph = CallLoopInputGraph().apply {
            addStartVertex(99)
            addEdge(0, TerminalInputLabel(Term("a")), 1)
            addCallLoops(0, true, java.util.BitSet().apply { set(42) })
            addCallLoops(1, false, java.util.BitSet().apply { set(42) })
        }
        val actual = HashSet<Pair<Int, Int>>()
        val summary = ComponentGll.forEachPair(root.startState, graph, sources = setOf(0)) { x, y -> actual.add(x to y) }
        assertEquals(setOf(0 to 1), actual)
        assertEquals(setOf(99), graph.getInputStartVertices())
        assertEquals("component-epochs", summary.mode)
    }

    @Test fun nullSourceAndDistinctCollidingObjectsSurviveRetirement() {
        data class Vertex(val value: Int) { override fun hashCode() = 1 }
        val x = Vertex(1); val y = Vertex(2)
        val graph = InputGraph<Vertex?, TerminalInputLabel>().apply {
            addStartVertex(null); addStartVertex(x)
            addEdge(null, TerminalInputLabel(Term("a")), x)
            addEdge(x, TerminalInputLabel(Term("a")), y)
        }
        val actual = HashSet<Pair<Vertex?, Vertex?>>()
        ComponentGll.forEachPair(language(), graph) { a, b -> assertTrue(actual.add(a to b)) }
        assertEquals(setOf(null to null, null to x, null to y, x to x, x to y), actual)
    }

    @Test fun explicitSourcePreparesCompletionStateWhenTheStoredStartSetIsEmpty() {
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addEdge(0, TerminalInputLabel(Term("a")), 1)
        }
        val actual = HashSet<Pair<Int, Int>>()
        val summary = ComponentGll.forEachPair(language(), graph, sources = setOf(0)) { a, b -> actual.add(a to b) }
        assertEquals(setOf(0 to 0, 0 to 1), actual)
        assertTrue(graph.getInputStartVertices().isEmpty())
        assertEquals(0, summary.retainedRootRanges)
        assertEquals(0L, summary.remainingCompletionEndpoints)
    }

    @Test fun indexedOrdinaryEdgesRemainInTheCertifiedTopologyAfterRawAdjacencyWasCleared() = modes(true) {
        for (declareTarget in listOf(false, true)) {
        val graph = CallLoopInputGraph().apply {
            addStartVertex(1)
            if (declareTarget) addVertex(2)
            addEdge(1, TerminalInputLabel(Term("close")), 2)
            addCallLoops(1, true, java.util.BitSet().apply { set(99) })
            getEdges(1).clear()
        }
        val a = Nonterminal("epoch-stale-A")
        a.startState = RsmState(a, isStart = true)
        a.startState.addEdge(Term("close"), RsmState(a, isFinal = true))
        val root = Nonterminal("epoch-stale-root")
        root.startState = RsmState(root, isStart = true)
        root.startState.addEdge(a, RsmState(root, isFinal = true))
        val ordinary = Gll.gll(root.startState, graph, true).parse().map { it.inputFrom to it.inputTo }.toSet()
        assertEquals(setOf(1 to 2), ordinary)
        val actual = HashSet<Pair<Int, Int>>()
        ComponentGll.forEachPair(root.startState, graph) { a, b -> actual.add(a to b) }
        assertEquals(setOf(1 to 2), actual)
        }
    }

    @Test fun valueEqualDistinctRsmControlsUseLegacyBeforeAnyRetirement() {
        val a = Nonterminal("epoch-collision-A")
        a.startState = RsmState(a, isStart = true)
        val one = RsmState(a, isFinal = true, numId = 77)
        val two = RsmState(a, isFinal = true, numId = 77)
        assertEquals(one, two); assertNotSame(one, two)
        a.startState.addEdge(Term("a"), one); a.startState.addEdge(Term("b"), two)
        val root = Nonterminal("epoch-collision-root")
        root.startState = RsmState(root, isStart = true)
        root.startState.addEdge(a, RsmState(root, isFinal = true))
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0); addEdge(0, TerminalInputLabel(Term("a")), 1)
            addEdge(0, TerminalInputLabel(Term("b")), 2)
        }
        val actual = HashSet<Pair<Int, Int>>()
        val summary = ComponentGll.forEachPair(root.startState, graph) { x, y -> actual.add(x to y) }
        assertEquals(setOf(0 to 1, 0 to 2), actual)
        assertEquals("legacy-fallback", summary.mode)
        assertEquals(0L, summary.retiredComponents)
    }
}
