package parser.component

import org.junit.jupiter.api.Test
import org.ucfs.input.*
import org.ucfs.parser.BatchedGll
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.*

class PrefixSccMemoTest {
    private fun wrap(body: Nonterminal): RsmState {
        val root = Nonterminal("root"); root.startState = RsmState(root, isStart = true)
        root.startState.addEdge(body, RsmState(root, isFinal = true))
        return root.startState
    }
    private fun tailStar(carry: String = "carry", nullable: Boolean = true): Nonterminal {
        val a = Nonterminal("A"); a.startState = RsmState(a, isStart = true, isFinal = nullable)
        val called = RsmState(a); val end = RsmState(a, isFinal = true)
        a.startState.addEdge(Term(carry), called); called.addEdge(a, end)
        a.startState.addEdge(Term("a"), end)
        return a
    }
    private fun <T> mode(enabled: Boolean = true, body: () -> T): T {
        val values = mapOf("ucfs.reach.compact" to "true", "ucfs.gll.prefix-scc" to enabled.toString(),
            "ucfs.gll.return-terminal-step" to "true", "ucfs.gll.grouped-returns" to "true")
        val old = values.keys.associateWith { System.getProperty(it) }
        try { values.forEach { (key, value) -> System.setProperty(key, value) }; return body() }
        finally { old.forEach { (key, value) -> if (value == null) System.clearProperty(key) else System.setProperty(key, value) } }
    }
    private fun <V> pairs(parser: Gll<V, TerminalInputLabel>) =
        parser.parse().map { it.inputFrom to it.inputTo }.toSet()

    @Test fun aRecursiveRingSharesOneSummaryWithoutDuplicatingSelfReturnEdges(): Unit = mode {
        val a = tailStar(); val graph = InputGraph<String, TerminalInputLabel>().apply {
            addStartVertex("v0")
            repeat(128) { addEdge("v$it", TerminalInputLabel(Term("carry")), "v${(it + 1) % 128}") }
            addEdge("v127", TerminalInputLabel(Term("a")), "out")
        }
        val expected = (0 until 128).mapTo(mutableSetOf()) { "v0" to "v$it" } + ("v0" to "out")
        val baseline = mode(false) { Gll.gll(wrap(a), graph, true).also { assertEquals(expected, pairs(it)) } }
        val parser = Gll.gll(wrap(a), graph, true)
        assertEquals(expected, pairs(parser))
        println("PrefixScc ring baselineRanges=${baseline.ctx.sppfStorage.internedNodeCount} memoRanges=${parser.ctx.sppfStorage.internedNodeCount}")
        val nodes = parser.ctx.gss.nodes.values.filter { it.rsm === a.startState }
        assertEquals(1, nodes.size, "all128 starts have the same NT endpoint relation")
        assertEquals(2, nodes.sumOf { it.outgoingEdges.size }, "one root return plus one exact self-tail return")
    }
    @Test fun originalQueryRootsSurviveAliasingAndLateCallerReplay(): Unit = mode {
        val a = tailStar(); val graph = InputGraph<String, TerminalInputLabel>().apply {
            addStartVertex("u"); addStartVertex("v")
            addEdge("u", TerminalInputLabel(Term("carry")), "v")
            addEdge("v", TerminalInputLabel(Term("carry")), "u")
            addEdge("v", TerminalInputLabel(Term("a")), "out")
        }
        assertEquals(setOf("u" to "u", "u" to "v", "u" to "out", "v" to "u", "v" to "v", "v" to "out"),
            pairs(Gll.gll(wrap(a), graph, true)))
    }
    @Test fun aBalancedPrefixWithRequiredSuffixDoesNotCertifyFreePrefixClosure() {
        for (enabled in listOf(false, true)) mode(enabled) {
            val a = Nonterminal("A"); a.startState = RsmState(a, isStart = true, isFinal = true)
            val called = RsmState(a); val returned = RsmState(a); val end = RsmState(a, isFinal = true)
            a.startState.addEdge(Term("n"), called); called.addEdge(a, returned)
            returned.addEdge(Term("a"), end)
            val graph = InputGraph<String, TerminalInputLabel>().apply {
                addStartVertex("u"); addStartVertex("v")
                addEdge("u", TerminalInputLabel(Term("n")), "v")
                addEdge("v", TerminalInputLabel(Term("n")), "u")
                addEdge("v", TerminalInputLabel(Term("a")), "out")
            }
            assertEquals(setOf("u" to "u", "u" to "out", "v" to "v"), pairs(Gll.gll(wrap(a), graph, true)))
        }
    }
    @Test fun oneWayReachabilityDoesNotGiveTheSecondStartTheFirstExit(): Unit = mode {
        val a = tailStar(nullable = false)
        val graph = InputGraph<String, TerminalInputLabel>().apply {
            addStartVertex("u"); addStartVertex("v")
            addEdge("u", TerminalInputLabel(Term("carry")), "v")
            addEdge("u", TerminalInputLabel(Term("a")), "left")
            addEdge("v", TerminalInputLabel(Term("a")), "right")
        }
        assertEquals(setOf("u" to "left", "u" to "right", "v" to "right"), pairs(Gll.gll(wrap(a), graph, true)))
    }
    @Test fun aPrefixCertificateForOneNonterminalDoesNotLeakIntoAnother(): Unit = mode {
        val a = tailStar()
        val b = Nonterminal("B"); b.startState = RsmState(b, isStart = true)
        b.startState.addEdge(Term("a"), RsmState(b, isFinal = true))
        val top = Nonterminal("T"); top.startState = RsmState(top, isStart = true)
        val end = RsmState(top, isFinal = true); val afterB = RsmState(top)
        top.startState.addEdge(a, end); top.startState.addEdge(b, afterB); afterB.addEdge(Term("b"), end)
        val graph = InputGraph<String, TerminalInputLabel>().apply {
            addStartVertex("u"); addStartVertex("v")
            addEdge("u", TerminalInputLabel(Term("carry")), "v")
            addEdge("v", TerminalInputLabel(Term("carry")), "u")
            addEdge("v", TerminalInputLabel(Term("a")), "out")
            addEdge("out", TerminalInputLabel(Term("b")), "last")
        }
        assertEquals(setOf("u" to "u", "u" to "v", "u" to "out", "v" to "u", "v" to "v", "v" to "out", "v" to "last"),
            pairs(Gll.gll(wrap(top), graph, true)))
    }
    @Test fun aShadowedSelfLoopCannotCertifyTheOrdinaryFirstMatchPath(): Unit = mode {
        val a = Nonterminal("A"); a.startState = RsmState(a, isStart = true, isFinal = true)
        a.startState.addEdge(Term("t"), RsmState(a)); a.startState.addEdge(Term("t"), a.startState)
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0); addStartVertex(1)
            addEdge(0, TerminalInputLabel(Term("t")), 1); addEdge(1, TerminalInputLabel(Term("t")), 0)
        }
        assertEquals(setOf(0 to 0, 1 to 1), pairs(Gll.gll(wrap(a), graph, true)))
    }
    @Test fun directSelfLoopCertificatesArePreparedAfterPreparseGraphEdits(): Unit = mode {
        val a = Nonterminal("A"); a.startState = RsmState(a, isStart = true, isFinal = true)
        a.startState.addEdge(Term("t"), a.startState)
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0); addStartVertex(1)
            addEdge(0, TerminalInputLabel(Term("t")), 1); addEdge(1, TerminalInputLabel(Term("t")), 0)
        }
        val parser = Gll.gll(wrap(a), graph, true)
        graph.removeEdge(1, TerminalInputLabel(Term("t")), 0)
        assertEquals(setOf(0 to 0, 0 to 1, 1 to 1), pairs(parser))
    }
    @Test fun structurallyEqualDistinctControlEntriesRetainBaselineMemoization(): Unit = mode {
        val x1 = Nonterminal("X"); x1.startState = RsmState(x1, isStart = true, numId = 0)
        val x2 = Nonterminal("X"); x2.startState = RsmState(x2, isStart = true, numId = 0)
        assertNotSame(x1.startState, x2.startState); assertEquals(x1.startState, x2.startState)
        x1.startState.addEdge(Term("t"), x1.startState)
        x1.startState.addEdge(Term("a"), RsmState(x1, isFinal = true, numId = 1))
        val top = Nonterminal("T"); top.startState = RsmState(top, isStart = true)
        val call1 = RsmState(top); val call2 = RsmState(top); val returned2 = RsmState(top); val end = RsmState(top, isFinal = true)
        top.startState.addEdge(Term("p"), call1); call1.addEdge(x1, end)
        top.startState.addEdge(Term("q"), call2); call2.addEdge(x2, returned2); returned2.addEdge(Term("y"), end)
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(9)
            addEdge(9, TerminalInputLabel(Term("p")), 1); addEdge(9, TerminalInputLabel(Term("q")), 0)
            addEdge(0, TerminalInputLabel(Term("t")), 1); addEdge(1, TerminalInputLabel(Term("t")), 0)
            addEdge(1, TerminalInputLabel(Term("a")), 2); addEdge(2, TerminalInputLabel(Term("y")), 3)
        }
        assertEquals(setOf(9 to 2), pairs(Gll.gll(wrap(top), graph, true)))
    }
    @Test fun fullForestAndDisabledModesKeepTheirOriginalEntries() {
        for ((enabled, reach) in listOf(false to true, true to false)) mode(enabled) {
            val a = tailStar(); val graph = InputGraph<Int, TerminalInputLabel>().apply {
                addStartVertex(0)
                repeat(16) { addEdge(it, TerminalInputLabel(Term("carry")), (it + 1) % 16) }
                addEdge(15, TerminalInputLabel(Term("a")), 99)
            }
            val parser = Gll.gll(wrap(a), graph, reach)
            assertEquals((0 until 16).mapTo(mutableSetOf()) { 0 to it } + (0 to 99), pairs(parser))
            assertEquals(16, parser.ctx.gss.nodes.values.count { it.rsm === a.startState })
        }
    }
    @Test fun sourceBatchesKeepAllOriginalRootsAndReuseOneStaticPreparation(): Unit = mode {
        class CountingGraph : InputGraph<String, TerminalInputLabel>(), ITerminalSetInputGraph<String, TerminalInputLabel> {
            var preparations = 0
            override fun preferIndexedLookup(from: String) = false
            override fun getEdgesMatching(from: String, terminal: ITerminal) = getEdges(from).filter { it.label.terminal == terminal }
            override fun newTerminalSetMatcher(): TerminalSetMatcher<String> {
                preparations++
                return DefaultTerminalSetMatcher(this)
            }
        }
        val graph = CountingGraph().apply {
            addStartVertex("u"); addStartVertex("v")
            addEdge("u", TerminalInputLabel(Term("carry")), "v")
            addEdge("v", TerminalInputLabel(Term("carry")), "u")
            addEdge("v", TerminalInputLabel(Term("a")), "out")
        }
        val output = mutableSetOf<Pair<String, String>>()
        BatchedGll.forEachBatch(wrap(tailStar()), graph, 1, true) { roots -> output.addAll(roots.map { it.inputFrom to it.inputTo }) }
        assertEquals(setOf("u" to "u", "u" to "v", "u" to "out", "v" to "u", "v" to "v", "v" to "out"), output)
        assertEquals(setOf("u", "v"), graph.getInputStartVertices())
        assertEquals(1, graph.preparations, "a static partition is reused across both source groups")
    }

    @Test fun grammarEditsBeforeTheFirstParseCanInvalidateThePrefixCertificate(): Unit = mode {
        val a = Nonterminal("A"); a.startState = RsmState(a, isStart = true, isFinal = true)
        a.startState.addEdge(Term("t"), a.startState)
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0); addStartVertex(1)
            addEdge(0, TerminalInputLabel(Term("t")), 1); addEdge(1, TerminalInputLabel(Term("t")), 0)
        }
        val parser = Gll.gll(wrap(a), graph, true)
        a.startState.terminalEdgesStorage.clear(); a.startState.addEdge(Term("t"), RsmState(a))
        assertEquals(setOf(0 to 0, 1 to 1), pairs(parser))
    }
    @Test fun equalValuedDistinctInternalControlsAlsoRequireCollisionFallback(): Unit = mode {
        val a = Nonterminal("A"); a.startState = RsmState(a, isStart = true)
        val tail = RsmState(a); val end = RsmState(a, isFinal = true)
        val first = RsmState(a, numId = 42); val second = RsmState(a, numId = 42)
        assertNotSame(first, second); assertEquals(first, second)
        a.startState.addEdge(Term("carry"), tail); tail.addEdge(a, end)
        a.startState.addEdge(Term("p"), first); first.addEdge(Term("a"), end)
        a.startState.addEdge(Term("q"), second); second.addEdge(Term("b"), end)
        val graph = InputGraph<String, TerminalInputLabel>().apply {
            addStartVertex("u"); addStartVertex("v")
            addEdge("u", TerminalInputLabel(Term("carry")), "v")
            addEdge("v", TerminalInputLabel(Term("carry")), "u")
            addEdge("u", TerminalInputLabel(Term("p")), "x")
            addEdge("v", TerminalInputLabel(Term("q")), "x")
            addEdge("x", TerminalInputLabel(Term("a")), "left")
            addEdge("x", TerminalInputLabel(Term("b")), "right")
        }
        assertEquals(setOf("u" to "left", "u" to "right", "v" to "left", "v" to "right"),
            pairs(Gll.gll(wrap(a), graph, true)))
    }


    @Test fun nullableVertexValuesCanBeRepresentativesWithoutLosingMembers(): Unit = mode {
        val graph = InputGraph<String?, TerminalInputLabel>().apply {
            addStartVertex(null); addStartVertex("v")
            addEdge(null, TerminalInputLabel(Term("carry")), "v")
            addEdge("v", TerminalInputLabel(Term("carry")), null)
            addEdge("v", TerminalInputLabel(Term("a")), "out")
        }
        val a = tailStar(); val parser = Gll.gll(wrap(a), graph, true)
        assertEquals(setOf(null to null, null to "v", null to "out", "v" to null, "v" to "v", "v" to "out"), pairs(parser))
        assertEquals(1, parser.ctx.gss.nodes.values.count { it.rsm === a.startState })
    }
    @Test fun twoCertifiedLabelsCanJointlyConnectAComponent(): Unit = mode {
        val a = tailStar(); val next = RsmState(a)
        val end = a.startState.terminalEdgesStorage.last().destinationState
        a.startState.addEdge(Term("skip"), next); next.addEdge(a, end)
        val graph = InputGraph<String, TerminalInputLabel>().apply {
            addStartVertex("u"); addStartVertex("v")
            addEdge("u", TerminalInputLabel(Term("carry")), "v")
            addEdge("v", TerminalInputLabel(Term("skip")), "u")
            addEdge("v", TerminalInputLabel(Term("a")), "out")
        }
        val parser = Gll.gll(wrap(a), graph, true)
        assertEquals(setOf("u" to "u", "u" to "v", "u" to "out", "v" to "u", "v" to "v", "v" to "out"), pairs(parser))
        assertEquals(1, parser.ctx.gss.nodes.values.count { it.rsm === a.startState })
    }
    @Test fun unreachableMatcherFailureFallsBackButReachableFailureStillEscapes(): Unit = mode {
        class PartialGraph : InputGraph<String, TerminalInputLabel>(), ITerminalIndexedInputGraph<String, TerminalInputLabel> {
            override fun preferIndexedLookup(from: String) = from == "bad"
            override fun getEdgesMatching(from: String, terminal: ITerminal): List<Edge<String, TerminalInputLabel>> {
                require(from != "bad") { "intentional unreachable matching error" }
                return getEdges(from).filter { it.label.terminal == terminal }
            }
        }
        val graph = PartialGraph().apply {
            addStartVertex("u"); addStartVertex("v"); addVertex("bad")
            addEdge("u", TerminalInputLabel(Term("carry")), "v")
            addEdge("v", TerminalInputLabel(Term("carry")), "u")
            addEdge("v", TerminalInputLabel(Term("a")), "out")
        }
        val a = tailStar(); val start = wrap(a); val parser = Gll.gll(start, graph, true)
        assertEquals(setOf("u" to "u", "u" to "v", "u" to "out", "v" to "u", "v" to "v", "v" to "out"), pairs(parser))
        assertEquals(2, parser.ctx.gss.nodes.values.count { it.rsm === a.startState }, "unreachable error disables this optional preparation")
        graph.addStartVertex("bad")
        assertFailsWith<IllegalArgumentException> { Gll.gll(start, graph, true).parse() }
    }
    @Test fun theEnableFlagIsCapturedWhilePreparationRemainsLazy(): Unit = mode(false) {
        val a = tailStar(); val graph = InputGraph<String, TerminalInputLabel>().apply {
            addStartVertex("u"); addStartVertex("v")
            addEdge("u", TerminalInputLabel(Term("carry")), "v")
            addEdge("v", TerminalInputLabel(Term("carry")), "u")
            addEdge("v", TerminalInputLabel(Term("a")), "out")
        }
        val parser = mode { Gll.gll(wrap(a), graph, true) }
        assertEquals(setOf("u" to "u", "u" to "v", "u" to "out", "v" to "u", "v" to "v", "v" to "out"), pairs(parser))
        assertEquals(1, parser.ctx.gss.nodes.values.count { it.rsm === a.startState })
    }


    @Test fun repeatedDirectParseCannotReuseAnInvalidatedComponent() {
        for (enabled in listOf(false, true)) mode(enabled) {
            val a = Nonterminal("A"); a.startState = RsmState(a, isStart = true, isFinal = true)
            a.startState.addEdge(Term("t"), a.startState)
            val graph = InputGraph<Int, TerminalInputLabel>().apply {
                addStartVertex(0)
                addEdge(1, TerminalInputLabel(Term("t")), 2); addEdge(2, TerminalInputLabel(Term("t")), 1)
            }
            val parser = Gll.gll(wrap(a), graph, true)
            assertEquals(setOf(0 to 0), pairs(parser))
            graph.removeEdge(1, TerminalInputLabel(Term("t")), 2)
            graph.removeEdge(2, TerminalInputLabel(Term("t")), 1)
            graph.getInputStartVertices().clear(); graph.addStartVertex(1); graph.addStartVertex(2)
            assertEquals(setOf(1 to 1, 2 to 2), pairs(parser))
        }
    }
    @Test fun aFirstSelfLoopStillCertifiesWhenAnEqualDeadTransitionFollows() {
        for (enabled in listOf(false, true)) mode(enabled) {
            val a = Nonterminal("A"); a.startState = RsmState(a, isStart = true, isFinal = true)
            a.startState.addEdge(Term("t"), a.startState); a.startState.addEdge(Term("t"), RsmState(a))
            val graph = InputGraph<Int, TerminalInputLabel>().apply {
                addStartVertex(0); addStartVertex(1)
                addEdge(0, TerminalInputLabel(Term("t")), 1); addEdge(1, TerminalInputLabel(Term("t")), 0)
            }
            val parser = Gll.gll(wrap(a), graph, true)
            assertEquals(setOf(0 to 0, 0 to 1, 1 to 0, 1 to 1), pairs(parser))
            assertEquals(if (enabled) 1 else 2, parser.ctx.gss.nodes.values.count { it.rsm === a.startState })
        }
    }
    @Test fun singletonPartitionsRetainNoDenseCellsAndSharedPartitionsRemainCounted(): Unit = mode {
        for (cycle in listOf(false, true)) {
            val top = Nonterminal("T"); top.startState = RsmState(top, isStart = true)
            val end = RsmState(top, isFinal = true)
            repeat(8) { i ->
                val a = Nonterminal("A$i"); a.startState = RsmState(a, isStart = true, isFinal = true)
                a.startState.addEdge(Term("t$i"), a.startState); top.startState.addEdge(a, end)
            }
            val graph = InputGraph<Int, TerminalInputLabel>().apply {
                repeat(64) { addVertex(it) }; addStartVertex(0)
                if (cycle) {
                    addEdge(0, TerminalInputLabel(Term("t0")), 1)
                    addEdge(1, TerminalInputLabel(Term("t0")), 0)
                }
            }
            val capture = java.io.ByteArrayOutputStream(); val previous = System.err
            val oldProgress = System.getProperty("ucfs.gll.progress")
            try {
                System.setProperty("ucfs.gll.progress", "true")
                System.setErr(java.io.PrintStream(capture))
                val expected = if (cycle) setOf(0 to 0, 0 to 1) else setOf(0 to 0)
                assertEquals(expected, pairs(Gll.gll(wrap(top), graph, true)))
            } finally {
                System.setErr(previous)
                if (oldProgress == null) System.clearProperty("ucfs.gll.progress") else System.setProperty("ucfs.gll.progress", oldProgress)
            }
            val values = Regex("dense_cached_cells=([0-9]+)").findAll(capture.toString()).map { it.groupValues[1].toLong() }.toList()
            assertEquals(listOf(if (cycle) 64L else 0L), values, "count actual arrays in the cached partition records")
        }
    }


    @Test fun repeatedOptInCallsRecomputeCompleteRootsWithCapturedModes(): Unit = mode {
        val a = tailStar(); val graph = InputGraph<String, TerminalInputLabel>().apply {
            addStartVertex("u"); addStartVertex("v")
            addEdge("u", TerminalInputLabel(Term("carry")), "v")
            addEdge("v", TerminalInputLabel(Term("carry")), "u")
            addEdge("v", TerminalInputLabel(Term("a")), "out")
        }
        val parser = Gll.gll(wrap(a), graph, true)
        val expected = setOf("u" to "u", "u" to "v", "u" to "out", "v" to "u", "v" to "v", "v" to "out")
        assertEquals(expected, pairs(parser))
        val previous = parser.ctx
        assertEquals(expected, pairs(parser))
        assertNotSame(previous, parser.ctx, "canonical histories do not outlive their static graph interval")
        assertEquals(1, parser.ctx.gss.nodes.values.count { it.rsm === a.startState })
    }

}
