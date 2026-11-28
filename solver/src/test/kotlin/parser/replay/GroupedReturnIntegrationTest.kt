package parser.replay

import org.junit.jupiter.api.Test
import org.ucfs.input.IInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.assertEquals
import kotlin.random.Random

class GroupedReturnIntegrationTest {
    private fun wrap(nt: Nonterminal): RsmState {
        val root = Nonterminal("root"); root.startState = RsmState(root, isStart = true)
        root.startState.addEdge(nt, RsmState(root, isFinal = true)); return root.startState
    }
    private fun grammar(width: Int): RsmState {
        val s = Nonterminal("S"); s.startState = RsmState(s, isStart = true, isFinal = true)
        val tail = RsmState(s); tail.addEdge(s, RsmState(s, isFinal = true))
        repeat(width) { index ->
            val call = RsmState(s); val returned = RsmState(s)
            s.startState.addEdge(Term("o$index"), call); call.addEdge(s, returned)
            returned.addEdge(Term("c$index"), tail)
        }
        return wrap(s)
    }
    private fun input(width: Int, sources: List<Int>) = InputGraph<Int, TerminalInputLabel>().apply {
        sources.forEach { source ->
            addStartVertex(source)
            repeat(width) { addEdge(source, TerminalInputLabel(Term("o$it")), 1) }
        }
        repeat(width) { addEdge(1, TerminalInputLabel(Term("c$it")), 2) }
    }
    private fun parser(start: RsmState, input: IInputGraph<Int, TerminalInputLabel>, grouped: Boolean,
                       reach: Boolean = true, compact: Boolean = true): Gll<Int, TerminalInputLabel> {
        val settings = mapOf("ucfs.reach.compact" to compact.toString(),
            "ucfs.gll.return-terminal-step" to "true", "ucfs.gll.grouped-returns" to grouped.toString())
        val old = settings.keys.associateWith { System.getProperty(it) }
        try {
            settings.forEach { (key, value) -> System.setProperty(key, value) }
            return Gll.gll(start, input, reach)
        } finally { old.forEach { (key, value) -> if (value == null) System.clearProperty(key) else System.setProperty(key, value) } }
    }
    private fun edges(gll: Gll<Int, TerminalInputLabel>) =
        gll.ctx.gss.nodes.values.sumOf { it.outgoingEdges.size }

    @Test fun eligibleSlotsShareStorageWithoutChangingTheCompletedPairs() {
        val start = grammar(256); val graph = input(256, listOf(0))
        val old = parser(start, graph, false); val grouped = parser(start, graph, true)
        val expected = setOf(0 to 0, 0 to 2)
        assertEquals(expected, old.parse().map { it.inputFrom to it.inputTo }.toSet())
        assertEquals(expected, grouped.parse().map { it.inputFrom to it.inputTo }.toSet())
        assertEquals(258, edges(old))
        assertEquals(2, edges(grouped), "eligible physical edges must be replaced by one return group")
    }
    @Test fun distinctCallersKeepBothOrigins() {
        val start = grammar(128); val graph = input(128, listOf(0, 10))
        val grouped = parser(start, graph, true)
        assertEquals(setOf(0 to 0, 0 to 2, 10 to 10, 10 to 2),
            grouped.parse().map { it.inputFrom to it.inputTo }.toSet())
        assertEquals(4, edges(grouped))
    }
    @Test fun aCalleeCompletedThroughAnIneligibleReturnIsReplayedToALaterGroup() {
        val a = Nonterminal("A"); a.startState = RsmState(a, isStart = true)
        val b = Nonterminal("B"); b.startState = RsmState(b, isStart = true, isFinal = true)
        val eligibleCall = RsmState(a); val finalCall = RsmState(a)
        val returned = RsmState(a); val end = RsmState(a, isFinal = true)
        a.startState.addEdge(Term("open-eligible"), eligibleCall); eligibleCall.addEdge(b, returned)
        a.startState.addEdge(Term("open-final"), finalCall); finalCall.addEdge(b, end)
        returned.addEdge(Term("close"), end)
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0); addEdge(0, TerminalInputLabel(Term("open-eligible")), 1)
            addEdge(0, TerminalInputLabel(Term("open-final")), 1)
            addEdge(1, TerminalInputLabel(Term("close")), 2)
        }
        assertEquals(setOf(0 to 1, 0 to 2), parser(wrap(a), graph, true).parse().map { it.inputFrom to it.inputTo }.toSet())
    }
    @Test fun anEmptyFirstFlushDoesNotHideTheNextLiveGroup() {
        val a = Nonterminal("A"); a.startState = RsmState(a, isStart = true)
        val b = Nonterminal("B"); b.startState = RsmState(b, isStart = true, isFinal = true)
        val end = RsmState(a, isFinal = true)
        for ((name, destination) in listOf("live" to end, "dead" to RsmState(a))) {
            val call = RsmState(a); val returned = RsmState(a)
            a.startState.addEdge(Term("open-$name"), call); call.addEdge(b, returned)
            returned.addEdge(Term("close-$name"), destination)
        }
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0); addEdge(0, TerminalInputLabel(Term("open-live")), 1)
            addEdge(0, TerminalInputLabel(Term("open-dead")), 1)
            addEdge(1, TerminalInputLabel(Term("close-live")), 2)
        }
        assertEquals(setOf(0 to 2), parser(wrap(a), graph, true).parse().map { it.inputFrom to it.inputTo }.toSet())
    }
    @Test fun fullForestAndNoncompactRangesKeepTheOriginalEdges() {
        val start = grammar(1); val graph = input(1, listOf(0))
        for ((reach, compact) in listOf(false to true, true to false)) {
            val parsed = parser(start, graph, true, reach, compact)
            assertEquals(setOf(0 to 0, 0 to 2), parsed.parse().map { it.inputFrom to it.inputTo }.toSet())
            assertEquals(3, edges(parsed))
        }
    }
    @Test fun nullableLeftRecursionReachesTheSameFiniteClosure() {
        val s = Nonterminal("Left"); s.startState = RsmState(s, isStart = true, isFinal = true)
        val returned = RsmState(s); s.startState.addEdge(s, returned)
        returned.addEdge(Term("a"), RsmState(s, isFinal = true))
        val start = wrap(s); val graph = InputGraph<Int, TerminalInputLabel>().apply {
            (0..2).forEach(::addStartVertex)
            for ((from, to) in listOf(0 to 1, 1 to 2, 2 to 1)) addEdge(from, TerminalInputLabel(Term("a")), to)
        }
        val expected = setOf(0 to 0, 0 to 1, 0 to 2, 1 to 1, 1 to 2, 2 to 1, 2 to 2)
        for (grouped in listOf(false, true))
            assertEquals(expected, parser(start, graph, grouped).parse().map { it.inputFrom to it.inputTo }.toSet())
    }
    @Test fun bothModesAgreeWithAnIndependentDyckAndNeutralOracle() {
        val random = Random(917)
        repeat(40) { case ->
            val s = Nonterminal("S"); s.startState = RsmState(s, isStart = true, isFinal = true)
            val tail = RsmState(s); tail.addEdge(s, RsmState(s, isFinal = true))
            s.startState.addEdge(Term("n"), tail)
            repeat(2) { index ->
                val call = RsmState(s); val returned = RsmState(s)
                s.startState.addEdge(Term("o$index"), call); call.addEdge(s, returned)
                returned.addEdge(Term("c$index"), tail)
            }
            val edges = mutableSetOf<Triple<Int, String, Int>>()
            repeat(15) { edges.add(Triple(random.nextInt(4),
                listOf("o0", "c0", "o1", "c1", "n", "noise").random(random), random.nextInt(4))) }
            val relation = (0..3).mapTo(mutableSetOf()) { it to it }
            relation.addAll(edges.filter { it.second == "n" }.map { it.first to it.third })
            var changed: Boolean
            do {
                changed = false; val old = relation.toSet()
                for ((from, middle) in old) for ((other, to) in old)
                    if (middle == other && relation.add(from to to)) changed = true
                repeat(2) { index ->
                    for (open in edges.filter { it.second == "o$index" })
                        for (close in edges.filter { it.second == "c$index" })
                            if ((open.third to close.first) in old && relation.add(open.first to close.third)) changed = true
                }
            } while (changed)
            val start = wrap(s)
            for (symbolicCapability in listOf(false, true)) {
                val graph = if (symbolicCapability) CallLoopInputGraph() else InputGraph<Int, TerminalInputLabel>()
                (0..3).forEach(graph::addStartVertex)
                edges.forEach { (from, label, to) -> graph.addEdge(from, TerminalInputLabel(Term(label)), to) }
                for (grouped in listOf(false, true)) assertEquals(relation,
                    parser(start, graph, grouped).parse().map { it.inputFrom to it.inputTo }.toSet(),
                    "case=$case grouped=$grouped capability=$symbolicCapability")
            }
        }
    }
}
