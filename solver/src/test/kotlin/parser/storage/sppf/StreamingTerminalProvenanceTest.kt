package parser.storage.sppf

import org.junit.jupiter.api.Test
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import org.ucfs.sppf.SppfStorage
import org.ucfs.sppf.node.InputRange
import org.ucfs.sppf.node.RangeSppfNode
import org.ucfs.sppf.node.RsmRange
import org.ucfs.sppf.node.TerminalType
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertSame

class StreamingTerminalProvenanceTest {
    private val a = Term("a")
    private val b = Term("b")
    private val c = Term("c")

    @Test
    fun markedRootIncludesChildrenAddedAfterAcceptance() {
        val nt = Nonterminal("N")
        val start = RsmState(nt, isStart = true)
        val end = RsmState(nt, isFinal = true)
        val storage = SppfStorage<Int>(collectTerminalProvenance = true)
        val input = InputRange(1, 3)
        val range = RsmRange(start, end)
        val first = storage.addNode(input, range, a)
        val root = storage.addNonterminalNode(input, range, start, first)
        storage.markRelevant(root)

        val second = storage.addNode(input, range, b)
        assertSame(root, storage.addNonterminalNode(input, range, start, second))
        assertEquals(setOf(Triple(1, a, 3), Triple(1, b, 3)),
            storage.terminalProvenance.map { Triple(it.from, it.terminal, it.to) }.toSet())
    }

    @Test
    fun fullParserAndStreamingParserFindSameRootsAndTerminals() {
        for (reverseRules in listOf(false, true)) {
            val grammar = ambiguousGrammar(reverseRules)
            val graph = InputGraph<Int, TerminalInputLabel>()
            for (vertex in 1..3) graph.addVertex(vertex)
            graph.addStartVertex(1)
            graph.addEdge(1, TerminalInputLabel(a), 2)
            graph.addEdge(2, TerminalInputLabel(b), 3)
            graph.addEdge(1, TerminalInputLabel(c), 3)

            val full = Gll.gll(grammar, graph).parse()
            val streaming = Gll.gll(grammar, graph, reachabilityOnly = false,
                collectTerminalProvenance = true)
            val streamingRoots = streaming.parse()
            assertEquals(full.map { it.inputFrom to it.inputTo }.toSet(),
                streamingRoots.map { it.inputFrom to it.inputTo }.toSet())
            assertEquals(fullTerminals(full), streaming.ctx.sppfStorage.terminalProvenance
                .map { Triple(it.from, it.terminal, it.to) }.toSet())
            assertEquals(setOf(Triple(1, a, 2), Triple(2, b, 3), Triple(1, c, 3)),
                fullTerminals(full))
        }
    }

    @Test
    fun randomDyckGraphsKeepTheSameTerminalUnion() {
        val random = Random(29)
        val open = Term("open")
        val close = Term("close")
        val normal = Term("normal")
        repeat(24) { case ->
            val s = Nonterminal("D$case")
            val start = RsmState(s, isStart = true, isFinal = true)
            val afterOpen = RsmState(s)
            val afterInner = RsmState(s)
            val afterClose = RsmState(s)
            val end = RsmState(s, isFinal = true)
            s.startState = start
            start.addEdge(open, afterOpen)
            afterOpen.addEdge(s, afterInner)
            afterInner.addEdge(close, afterClose)
            afterClose.addEdge(s, end)
            start.addEdge(normal, end)
            val fictive = Nonterminal("fictive$case")
            val fStart = RsmState(fictive, isStart = true)
            val fEnd = RsmState(fictive, isFinal = true)
            fictive.startState = fStart
            fStart.addEdge(s, fEnd)

            val graph = InputGraph<Int, TerminalInputLabel>()
            val size = 4 + random.nextInt(5)
            for (vertex in 0 until size) {
                graph.addVertex(vertex)
                graph.addStartVertex(vertex)
            }
            val labels = listOf(open, close, normal)
            repeat(6 + random.nextInt(13)) {
                graph.addEdge(random.nextInt(size), TerminalInputLabel(labels[random.nextInt(labels.size)]),
                    random.nextInt(size))
            }
            val full = Gll.gll(fStart, graph).parse()
            val streaming = Gll.gll(fStart, graph, false, true)
            val streamed = streaming.parse()
            assertEquals(full.map { it.inputFrom to it.inputTo }.toSet(),
                streamed.map { it.inputFrom to it.inputTo }.toSet(), "roots case $case")
            assertEquals(fullTerminals(full), streaming.ctx.sppfStorage.terminalProvenance
                .map { Triple(it.from, it.terminal, it.to) }.toSet(), "terminals case $case")

            val pushed = HashSet<Triple<Int, ITerminal, Int>>()
            val withSink = Gll.gll(fStart, graph, false, true) { edge ->
                pushed.add(Triple(edge.from, edge.terminal, edge.to))
            }
            val sinkRoots = withSink.parse()
            assertEquals(full.map { it.inputFrom to it.inputTo }.toSet(),
                sinkRoots.map { it.inputFrom to it.inputTo }.toSet(), "sink roots case $case")
            assertEquals(fullTerminals(full), pushed, "sink terminals case $case")
            assertEquals(emptySet(), withSink.ctx.sppfStorage.terminalProvenance)
        }
    }

    private fun ambiguousGrammar(reverseRules: Boolean): RsmState {
        val s = Nonterminal("S")
        val start = RsmState(s, isStart = true)
        val middle = RsmState(s)
        val end = RsmState(s, isFinal = true)
        s.startState = start
        if (reverseRules) start.addEdge(c, end)
        start.addEdge(a, middle)
        middle.addEdge(b, end)
        if (!reverseRules) start.addEdge(c, end)
        val fictive = Nonterminal("fictive")
        val fStart = RsmState(fictive, isStart = true)
        val fEnd = RsmState(fictive, isFinal = true)
        fictive.startState = fStart
        fStart.addEdge(s, fEnd)
        return fStart
    }

    private fun fullTerminals(roots: Set<RangeSppfNode<Int>>): Set<Triple<Int, ITerminal, Int>> {
        val seen = HashSet<RangeSppfNode<Int>>()
        val stack = ArrayDeque<RangeSppfNode<Int>>()
        stack.addAll(roots.filter { it.inputFrom != it.inputTo })
        val terminals = HashSet<Triple<Int, ITerminal, Int>>()
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            if (!seen.add(node)) continue
            val type = node.type
            if (type is TerminalType<*>) terminals.add(Triple(node.inputFrom, type.terminal, node.inputTo))
            stack.addAll(node.children)
        }
        return terminals
    }
}
