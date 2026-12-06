package parser.recognition

import org.junit.jupiter.api.Test
import org.ucfs.descriptors.Descriptor
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.BatchedGll
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.*

class RecognitionCompletionHistoryTest {
    private fun nt(name: String, nullable: Boolean = false) = Nonterminal(name).also {
        it.startState = RsmState(it, isStart = true, isFinal = nullable)
    }
    private fun wrap(body: Nonterminal): RsmState {
        val root = nt("root")
        root.startState.addEdge(body, RsmState(root, isFinal = true))
        return root.startState
    }
    private fun star(): Nonterminal = nt("A", true).also {
        it.startState.addEdge(Term("a"), it.startState)
    }
    private fun <T> mode(ends: Boolean = true, grouped: Boolean = false,
                         prefix: Boolean = false, compact: Boolean = true,
                         step: Boolean = grouped, body: () -> T): T {
        val flags = mapOf("ucfs.reach.endpoint-pops" to ends.toString(),
            "ucfs.reach.compact" to compact.toString(),
            "ucfs.reach.intern" to "true",
            "ucfs.gll.return-lookahead" to "true",
            "ucfs.gll.return-terminal-step" to step.toString(),
            "ucfs.gll.grouped-returns" to grouped.toString(),
            "ucfs.gll.prefix-scc" to prefix.toString())
        val previous = flags.keys.associateWith { System.getProperty(it) }
        try { flags.forEach { (key, value) -> System.setProperty(key, value) }; return body() }
        finally { previous.forEach { (key, value) ->
            if (value == null) System.clearProperty(key) else System.setProperty(key, value)
        } }
    }
    private fun <V> pairs(parser: Gll<V, TerminalInputLabel>) =
        parser.parse().map { it.inputFrom to it.inputTo }.toSet()

    // Break caught: retaining a Range record for every internal accepting event.
    @Test fun retainsOnlyRequiredRootsOnALongNullableChain(): Unit = mode {
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0)
            repeat(128) { addEdge(it, TerminalInputLabel(Term("a")), it + 1) }
        }
        val root = wrap(star())
        val expected = (0..128).mapTo(mutableSetOf()) { 0 to it }
        val baseline = mode(ends = false) { Gll.gll(root, graph, true).also { assertEquals(expected, pairs(it)) } }
        val candidate = Gll.gll(root, graph, true)
        assertEquals(expected, pairs(candidate))
        println("CompletionHistories baselineRanges=${baseline.ctx.sppfStorage.internedNodeCount} " +
            "candidateRanges=${candidate.ctx.sppfStorage.internedNodeCount}")
        assertEquals(129, candidate.ctx.sppfStorage.internedNodeCount,
            "internal completions must not retain canonical Range objects")
        assertEquals(0, candidate.ctx.gss.nodes.values.sumOf { it.popped.size },
            "compact old-pop replay must use endpoints, not internal Range objects")
    }

    // Break caught: treating duplicate end as permission to skip grammar successors.
    @Test fun distinctAcceptingSlotsAtTheSameEndStillRunTheirOutgoingTransitions(): Unit = mode {
        val a = nt("A"); val left = RsmState(a, isFinal = true); val right = RsmState(a, isFinal = true)
        a.startState.addEdge(Term("a"), left); a.startState.addEdge(Term("b"), right)
        left.addEdge(Term("c"), RsmState(a, isFinal = true))
        right.addEdge(Term("d"), RsmState(a, isFinal = true))
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0)
            addEdge(0, TerminalInputLabel(Term("a")), 1); addEdge(0, TerminalInputLabel(Term("b")), 1)
            addEdge(1, TerminalInputLabel(Term("c")), 2); addEdge(1, TerminalInputLabel(Term("d")), 3)
        }
        assertEquals(setOf(0 to 1, 0 to 2, 0 to 3), pairs(Gll.gll(wrap(a), graph, true)))
    }

    private fun lateCallers(): Pair<RsmState, InputGraph<Int, TerminalInputLabel>> {
        val a = nt("A", true); a.startState.addEdge(Term("a"), RsmState(a, isFinal = true))
        val s = nt("S"); val end = RsmState(s, isFinal = true)
        for ((name, label) in listOf("X" to "b", "Y" to "c")) {
            val called = nt(name); val returned = RsmState(called)
            called.startState.addEdge(a, returned)
            returned.addEdge(Term(label), RsmState(called, isFinal = true))
            s.startState.addEdge(called, end)
        }
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0)
            addEdge(0, TerminalInputLabel(Term("a")), 1)
            addEdge(0, TerminalInputLabel(Term("b")), 2); addEdge(0, TerminalInputLabel(Term("c")), 3)
            addEdge(1, TerminalInputLabel(Term("b")), 4); addEdge(1, TerminalInputLabel(Term("c")), 5)
        }
        return wrap(s) to graph
    }
    // LIFO explores one caller completely before creating the other one's return edge.
    @Test fun lateOrdinaryCallersReceiveOldNullableAndNonemptyEndpoints(): Unit = mode {
        val (root, graph) = lateCallers()
        assertEquals(setOf(0 to 2, 0 to 3, 0 to 4, 0 to 5), pairs(Gll.gll(root, graph, true)))
    }
    @Test fun lateDeferredGroupsReceiveEndpointsFromBeforeTheirCreation(): Unit = mode(grouped = true) {
        val (root, graph) = lateCallers()
        assertEquals(setOf(0 to 2, 0 to 3, 0 to 4, 0 to 5), pairs(Gll.gll(root, graph, true)))
    }

    // Break caught: confusing a suppressed canonical edge with a new late edge.
    @Test fun duplicateCanonicalEdgesDoNotReplayButNewLateEdgesMust(): Unit = mode(prefix = true, step = true) {
        val a = nt("A", true); a.startState.addEdge(Term("t"), a.startState)
        val s = nt("S"); val returned = RsmState(s); val end = RsmState(s, isFinal = true)
        s.startState.addEdge(a, returned); returned.addEdge(Term("b"), end)
        class CountingGraph : InputGraph<Int, TerminalInputLabel>(), ITerminalIndexedInputGraph<Int, TerminalInputLabel> {
            var bQueries = 0
            override fun preferIndexedLookup(from: Int) = true
            override fun getEdgesMatching(from: Int, terminal: ITerminal): List<org.ucfs.input.Edge<Int, TerminalInputLabel>> {
                if (terminal == Term("b")) bQueries++
                return getEdges(from).filter { it.label.terminal == terminal }
            }
        }
        val graph = CountingGraph().apply {
            addStartVertex(0)
            addEdge(0, TerminalInputLabel(Term("t")), 1); addEdge(1, TerminalInputLabel(Term("t")), 0)
            addEdge(0, TerminalInputLabel(Term("b")), 2); addEdge(1, TerminalInputLabel(Term("b")), 3)
        }
        val parser = Gll.gll(wrap(s), graph, true)
        assertEquals(setOf(0 to 2, 0 to 3), pairs(parser))
        val caller = parser.ctx.gss.nodes.values.single { it.rsm === s.startState }
        val queries = graph.bQueries
        parser.handleNonterminalEdge(Descriptor(1, caller, s.startState, parser.ctx.recognitionEmpty), returned, a)
        assertEquals(queries, graph.bQueries, "duplicate canonical registration must not replay old ends")
        assertNull(parser.ctx.descriptors.nextToHandle())

        // A fresh caller joining the same completed callee must get both old ends.
        val late = parser.ctx.gss.getOrCreateNode(999, s.startState)
        parser.handleNonterminalEdge(Descriptor(1, late, s.startState, parser.ctx.recognitionEmpty), returned, a)
        val delivered = mutableSetOf<Int>()
        var next = parser.ctx.descriptors.nextToHandle()
        while (next != null) {
            assertSame(late, next.gssNode); assertSame(end, next.rsmState)
            delivered.add(next.inputPosition)
            next = parser.ctx.descriptors.nextToHandle()
        }
        assertEquals(setOf(2, 3), delivered)
        assertEquals(queries + 2, graph.bQueries)
    }

    @Test fun aRecursiveFictiveEntryStillReturnsInternallyAndKeepsOriginalRoots(): Unit = mode {
        val root = nt("root"); val final = RsmState(root, isFinal = true); val returned = RsmState(root)
        val a = nt("A"); a.startState.addEdge(Term("a"), RsmState(a, isFinal = true))
        root.startState.addEdge(a, final)
        root.startState.addEdge(root, returned); returned.addEdge(Term("b"), final)
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0); addEdge(0, TerminalInputLabel(Term("a")), 1)
            addEdge(1, TerminalInputLabel(Term("b")), 2); addEdge(2, TerminalInputLabel(Term("b")), 3)
        }
        val parser = Gll.gll(root.startState, graph, true)
        val roots = parser.parse()
        assertEquals(setOf(0 to 1, 0 to 2, 0 to 3), roots.map { it.inputFrom to it.inputTo }.toSet())
        assertTrue(roots.all { it.rsmFrom === root.startState && it.rsmTo === final })
    }

    @Test fun equalValuedDistinctControlsKeepTheExistingLateReplayBehavior() {
        for (enabled in listOf(false, true)) for (aliasBeforeFactory in listOf(false, true)) mode(ends = enabled) {
            val a = nt("A"); val aEnd = RsmState(a, isFinal = true)
            a.startState.addEdge(Term("a"), aEnd); a.startState.addEdge(Term("b"), aEnd)
            val warm = nt("warm"); warm.startState.addEdge(a, RsmState(warm, isFinal = true))
            val s = nt("S"); val returned = RsmState(s); val end = RsmState(s, isFinal = true)
            val left = RsmState(s, numId = 42); val right = RsmState(s, numId = 43)
            assertNotSame(left, right)
            s.startState.addEdge(a, returned)
            returned.addEdge(Term("x"), left); returned.addEdge(Term("y"), right)
            left.addEdge(Term("c"), end); right.addEdge(Term("d"), end)
            val root = nt("root"); val final = RsmState(root, isFinal = true)
            root.startState.addEdge(s, final); root.startState.addEdge(warm, final)
            val graph = InputGraph<Int, TerminalInputLabel>().apply {
                addStartVertex(0)
                addEdge(0, TerminalInputLabel(Term("a")), 1); addEdge(0, TerminalInputLabel(Term("b")), 2)
                addEdge(1, TerminalInputLabel(Term("x")), 3); addEdge(2, TerminalInputLabel(Term("y")), 3)
                addEdge(3, TerminalInputLabel(Term("c")), 4); addEdge(3, TerminalInputLabel(Term("d")), 5)
            }
            // Warmup stores A's old pops in order2,1. Late S replays them;
            // LIFO reaches left first and its equal handled key suppresses right.
            if (aliasBeforeFactory) right.numId = 42
            val parser = Gll.gll(root.startState, graph, true)
            right.numId = 42
            assertEquals(left, right)
            assertEquals(setOf(0 to 1, 0 to 2, 0 to 4), pairs(parser))
            assertEquals(2, parser.ctx.gss.nodes.values.single { it.rsm === a.startState }.popped.size,
                "distinct equal-valued controls require baseline range-history fallback")
        }
    }

    @Test fun anAlreadyKnownEndpointCanStillBecomeARequiredRoot(): Unit = mode {
        val root = nt("root", true); val final = RsmState(root, isFinal = true)
        root.startState.addEdge(nt("A", true), final)
        val graph = InputGraph<Int, TerminalInputLabel>().apply { addStartVertex(0) }
        val roots = Gll.gll(root.startState, graph, true).parse()
        assertEquals(setOf(0 to 0), roots.map { it.inputFrom to it.inputTo }.toSet())
        assertTrue(roots.all { it.rsmFrom === root.startState && it.rsmTo === final })
    }

    @Test fun failedOptionalInspectionFallsBackWithoutHidingAReachableGrammarError() {
        for (reachable in listOf(false, true)) mode {
            val a = nt("A"); val end = RsmState(a, isFinal = true); val called = RsmState(a)
            a.startState.addEdge(Term("good"), end); a.startState.addEdge(Term("bad"), called)
            called.addEdge(Nonterminal("uninitialized"), end)
            val graph = InputGraph<Int, TerminalInputLabel>().apply {
                addStartVertex(0); addEdge(0, TerminalInputLabel(Term("good")), 1)
                if (reachable) addEdge(0, TerminalInputLabel(Term("bad")), 2)
            }
            val parser = Gll.gll(wrap(a), graph, true)
            if (reachable) assertFailsWith<UninitializedPropertyAccessException> { parser.parse() }
            else {
                assertEquals(setOf(0 to 1), pairs(parser))
                assertEquals(1, parser.ctx.gss.nodes.values.single { it.rsm === a.startState }.popped.size,
                    "incomplete optional grammar inspection must use baseline histories")
            }
        }
    }

    @Test fun balancedCyclesAndBatchesKeepTheSameFiniteRelation() {
        for (grouped in listOf(false, true)) for (prefix in listOf(false, true)) mode(grouped = grouped, prefix = prefix) {
            val s = nt("S", true); val called = RsmState(s); val returned = RsmState(s)
            s.startState.addEdge(Term("a"), called); called.addEdge(s, returned)
            returned.addEdge(Term("b"), RsmState(s, isFinal = true))
            val graph = InputGraph<Int, TerminalInputLabel>().apply {
                (0..3).forEach(::addStartVertex)
                addEdge(0, TerminalInputLabel(Term("a")), 1); addEdge(1, TerminalInputLabel(Term("a")), 1)
                addEdge(1, TerminalInputLabel(Term("b")), 2); addEdge(2, TerminalInputLabel(Term("b")), 3)
            }
            val expected = setOf(0 to 0, 0 to 2, 0 to 3, 1 to 1, 1 to 2, 1 to 3, 2 to 2, 3 to 3)
            val root = wrap(s)
            assertEquals(expected, pairs(Gll.gll(root, graph, true)))
            val batched = mutableSetOf<Pair<Int, Int>>()
            BatchedGll.forEachBatch(root, graph, 1, true) { roots -> batched.addAll(roots.map { it.inputFrom to it.inputTo }) }
            assertEquals(expected, batched)
        }
    }

    @Test fun leftRecursiveConcatenationReachesTheFixedPoint(): Unit = mode(grouped = true) {
        val s = nt("S"); val returned = RsmState(s); val end = RsmState(s, isFinal = true)
        s.startState.addEdge(s, returned); returned.addEdge(s, end); s.startState.addEdge(Term("a"), end)
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            (0..3).forEach(::addStartVertex)
            for ((from, to) in listOf(0 to 1, 1 to 2, 2 to 1, 2 to 3)) addEdge(from, TerminalInputLabel(Term("a")), to)
        }
        assertEquals(setOf(0 to 1, 0 to 2, 0 to 3, 1 to 1, 1 to 2, 1 to 3, 2 to 1, 2 to 2, 2 to 3),
            pairs(Gll.gll(wrap(s), graph, true)))
    }

    private data class CollisionVertex(val value: Int) { override fun hashCode() = 7 }
    @Test fun nullEqualAliasesAndCollisionsSurviveHistoryGrowth(): Unit = mode {
        val graph = InputGraph<CollisionVertex?, TerminalInputLabel>().apply {
            addStartVertex(null)
            addEdge(null, TerminalInputLabel(Term("a")), CollisionVertex(0))
            repeat(63) { addEdge(CollisionVertex(it), TerminalInputLabel(Term("a")), CollisionVertex(it + 1)) }
            addEdge(CollisionVertex(63), TerminalInputLabel(Term("a")), CollisionVertex(0))
        }
        val expected = (0..63).mapTo(mutableSetOf<Pair<CollisionVertex?, CollisionVertex?>>()) { null to CollisionVertex(it) }
        expected.add(null to null)
        assertEquals(expected, pairs(Gll.gll(wrap(star()), graph, true)))
    }

    @Test fun prefixMemoizationAndOriginalMultiSourceRootsWorkTogether(): Unit = mode(grouped = true, prefix = true) {
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0); addStartVertex(1)
            addEdge(0, TerminalInputLabel(Term("a")), 1); addEdge(1, TerminalInputLabel(Term("a")), 0)
            addEdge(1, TerminalInputLabel(Term("a")), 2)
        }
        assertEquals(setOf(0 to 0, 0 to 1, 0 to 2, 1 to 0, 1 to 1, 1 to 2), pairs(Gll.gll(wrap(star()), graph, true)))
    }

    @Test fun virtualTerminalSetReturnsKeepAllEnds(): Unit = mode(grouped = true) {
        val a = nt("A"); a.startState.addEdge(Term("normal"), RsmState(a, isFinal = true))
        val s = nt("S"); val called = RsmState(s); val returned = RsmState(s)
        s.startState.addEdge(Term("op--7"), called); called.addEdge(a, returned)
        returned.addEdge(Term("cp--7"), RsmState(s, isFinal = true))
        val graph = CallLoopInputGraph().apply {
            addStartVertex(0); addEdge(0, TerminalInputLabel(Term("normal")), 1)
            addEdge(0, TerminalInputLabel(Term("normal")), 2)
            addCallLoops(0, true, BitSet().apply { set(7) })
            addCallLoops(1, false, BitSet().apply { set(7) })
            addCallLoops(2, false, BitSet().apply { set(7) })
        }
        assertEquals(setOf(0 to 1, 0 to 2), pairs(Gll.gll(wrap(s), graph, true)))
    }

    // Break caught: opt-in histories reused after graph edits, or flags read again at parse.
    @Test fun repeatedDirectParseInvalidatesEndpointHistories(): Unit = mode {
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0); addEdge(0, TerminalInputLabel(Term("a")), 1)
        }
        val parser = Gll.gll(wrap(star()), graph, true)
        assertEquals(setOf(0 to 0, 0 to 1), pairs(parser))
        graph.addEdge(1, TerminalInputLabel(Term("a")), 2)
        System.setProperty("ucfs.reach.endpoint-pops", "false")
        assertEquals(setOf(0 to 0, 0 to 1, 0 to 2), pairs(parser))
        assertEquals(3, parser.ctx.sppfStorage.internedNodeCount)
    }

    // Public ctx replacement must never reactivate the factory's former graph.
    @Test fun replacingContextAfterParseKeepsTheReplacementOnRepeatedCalls() {
        for (prefix in listOf(false, true)) mode(ends = !prefix, prefix = prefix) {
            val root = wrap(star())
            fun graph(start: Int) = InputGraph<Int, TerminalInputLabel>().apply {
                addStartVertex(start); addEdge(start, TerminalInputLabel(Term("a")), start + 1)
            }
            val parser = Gll.gll(root, graph(0), true)
            assertEquals(setOf(0 to 0, 0 to 1), pairs(parser))
            parser.ctx = Gll.gll(root, graph(2), true).ctx
            repeat(2) { assertEquals(setOf(2 to 2, 2 to 3), pairs(parser)) }
        }
    }

    @Test fun replacingUnparsedContextDoesNotReturnToTheOriginalGraph() {
        for (prefix in listOf(false, true)) mode(ends = !prefix, prefix = prefix) {
            val root = wrap(star())
            fun graph(start: Int) = InputGraph<Int, TerminalInputLabel>().apply {
                addStartVertex(start); addEdge(start, TerminalInputLabel(Term("a")), start + 1)
            }
            val parser = Gll.gll(root, graph(0), true)
            parser.ctx = Gll.gll(root, graph(2), true).ctx
            repeat(2) { assertEquals(setOf(2 to 2, 2 to 3), pairs(parser)) }
        }
    }

    @Test fun replacingContextWithAnAlreadyParsedOneRebuildsItsOwnGraph() {
        for (prefix in listOf(false, true)) mode(ends = !prefix, prefix = prefix) {
            val root = wrap(star())
            val first = InputGraph<Int, TerminalInputLabel>().apply { addStartVertex(0) }
            val second = InputGraph<Int, TerminalInputLabel>().apply { addStartVertex(2) }
            val parser = Gll.gll(root, first, true)
            val replacement = Gll.gll(root, second, true)
            assertEquals(setOf(2 to 2), pairs(replacement))
            second.addEdge(2, TerminalInputLabel(Term("a")), 3)
            parser.ctx = replacement.ctx
            repeat(2) { assertEquals(setOf(2 to 2, 2 to 3), pairs(parser)) }
        }
    }

    @Test fun fullSpPFAndNoncompactReachKeepTheirExistingStorage() {
        for ((reach, compact) in listOf(false to true, true to false)) mode(compact = compact) {
            val graph = InputGraph<Int, TerminalInputLabel>().apply {
                addStartVertex(0); addEdge(0, TerminalInputLabel(Term("a")), 1)
            }
            val parser = Gll.gll(wrap(star()), graph, reach)
            assertEquals(setOf(0 to 0, 0 to 1), pairs(parser))
            assertTrue(parser.ctx.gss.nodes.values.sumOf { it.popped.size } >= 4)
            if (!reach) assertTrue(parser.ctx.parseResults.any { it.children.isNotEmpty() })
        }
    }

    @Test fun reachableInputErrorsAreNotHidden(): Unit = mode {
        val graph = object : InputGraph<Int, TerminalInputLabel>() {
            var fail = true
            override fun getEdges(from: Int) = if (fail && from == 1) throw IllegalArgumentException("reachable failure") else super.getEdges(from)
        }.apply { addStartVertex(0); addEdge(0, TerminalInputLabel(Term("a")), 1) }
        val parser = Gll.gll(wrap(star()), graph, true)
        val failure = assertFailsWith<IllegalArgumentException> { parser.parse() }
        assertEquals("reachable failure", failure.message)
        graph.fail = false
        assertEquals(setOf(0 to 0, 0 to 1), pairs(parser), "retry needs a fresh completion/descriptor context")
    }
}
