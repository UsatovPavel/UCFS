package parser.input

import org.junit.jupiter.api.Test
import org.ucfs.input.Edge
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.parser.DescriptorProbeLimitReached
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import org.ucfs.sppf.node.InputRange
import org.ucfs.sppf.node.RsmRange
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith
import java.util.BitSet

class TerminalIndexedGraphTest {
    @Test
    fun reachabilityOnlyNoInternModeReturnsEqualButSeparateNodes() {
        val previous = System.getProperty("ucfs.reach.intern")
        try {
            System.setProperty("ucfs.reach.intern", "false")
            val start = grammar(Term("op--5"), Term("normal"))
            val gll = Gll.gll(start, InputGraph<Int, TerminalInputLabel>(), reachabilityOnly = true)
            val input = InputRange(0, 1)
            val rsm = RsmRange(start, start.outgoingEdges[0].destinationState)
            val terminal = Term("normal")
            val first = gll.ctx.sppfStorage.addNode(input, rsm, terminal)
            val second = gll.ctx.sppfStorage.addNode(input, rsm, terminal)
            assertEquals(first, second)
            assertNotSame(first, second)
        } finally {
            if (previous == null) System.clearProperty("ucfs.reach.intern")
            else System.setProperty("ucfs.reach.intern", previous)
        }
    }

    @Test
    fun noInternModeRejectsUniqueRangeProbe() {
        val oldIntern = System.getProperty("ucfs.reach.intern")
        val oldProbe = System.getProperty("ucfs.reach.probe.nodes")
        try {
            System.setProperty("ucfs.reach.intern", "false")
            System.setProperty("ucfs.reach.probe.nodes", "5")
            val start = grammar(Term("op--5"), Term("normal"))
            assertFailsWith<IllegalArgumentException> {
                Gll.gll(start, InputGraph<Int, TerminalInputLabel>(), reachabilityOnly = true)
            }
        } finally {
            if (oldIntern == null) System.clearProperty("ucfs.reach.intern")
            else System.setProperty("ucfs.reach.intern", oldIntern)
            if (oldProbe == null) System.clearProperty("ucfs.reach.probe.nodes")
            else System.setProperty("ucfs.reach.probe.nodes", oldProbe)
        }
    }

    @Test
    fun descriptorProbeStopsAfterConfiguredWork() {
        val previous = System.getProperty("ucfs.reach.probe.descriptors")
        try {
            System.setProperty("ucfs.reach.probe.descriptors", "1")
            val start = grammar(Term("op--5"), Term("normal"))
            val graph = InputGraph<Int, TerminalInputLabel>()
            graph.addStartVertex(0)
            val thrown = assertFailsWith<DescriptorProbeLimitReached> {
                Gll.gll(start, graph, reachabilityOnly = true).parse()
            }
            assertTrue(thrown.message.orEmpty().startsWith("descriptor-probe processed=1 "))
        } finally {
            if (previous == null) System.clearProperty("ucfs.reach.probe.descriptors")
            else System.setProperty("ucfs.reach.probe.descriptors", previous)
        }
    }

    @Test
    fun descriptorProbeHasSamePrefixWithAndWithoutRangeInterning() {
        val oldIntern = System.getProperty("ucfs.reach.intern")
        val oldProbe = System.getProperty("ucfs.reach.probe.descriptors")
        try {
            System.setProperty("ucfs.reach.probe.descriptors", "3")
            val open = Term("op--5")
            val normal = Term("normal")
            val start = grammar(open, normal)
            val graph = InputGraph<Int, TerminalInputLabel>()
            graph.addStartVertex(0)
            graph.addVertex(1)
            graph.addEdge(0, TerminalInputLabel(open), 0)
            graph.addEdge(0, TerminalInputLabel(normal), 1)

            fun prefix(intern: Boolean): String {
                System.setProperty("ucfs.reach.intern", intern.toString())
                return assertFailsWith<DescriptorProbeLimitReached> {
                    Gll.gll(start, graph, reachabilityOnly = true).parse()
                }.message.orEmpty()
            }

            val withIntern = prefix(true)
            val withoutIntern = prefix(false)
            assertEquals(withIntern, withoutIntern)
            assertTrue(withIntern.startsWith("descriptor-probe processed=3 fingerprint="))
            println("DescriptorProbeFingerprint $withIntern")
        } finally {
            if (oldIntern == null) System.clearProperty("ucfs.reach.intern")
            else System.setProperty("ucfs.reach.intern", oldIntern)
            if (oldProbe == null) System.clearProperty("ucfs.reach.probe.descriptors")
            else System.setProperty("ucfs.reach.probe.descriptors", oldProbe)
        }
    }

    @Test
    fun repeatedIndexedLookupParsesEachTerminalOnlyOnce() {
        class CountedName(private val text: String) {
            var calls = 0
            override fun toString(): String {
                calls++
                return text
            }
        }

        val name = CountedName("op--5")
        val terminal = Term(name)
        val graph = CallLoopInputGraph()
        graph.addCallLoops(0, true, BitSet().apply { set(5) })

        repeat(100) {
            assertEquals(listOf(Edge(TerminalInputLabel(terminal), 0)), graph.getEdgesMatching(0, terminal))
        }
        assertEquals(1, name.calls)
    }

    @Test
    fun openAndCloseMasksAndOrdinarySelfLoopRemainIndependent() {
        val graph = CallLoopInputGraph()
        val open = Term("op--5")
        val close = Term("cp--7")
        graph.addCallLoops(0, true, BitSet().apply { set(5) })
        graph.addCallLoops(0, false, BitSet().apply { set(7) })
        graph.addEdge(0, TerminalInputLabel(open), 0)

        assertEquals(1, graph.getEdgesMatching(0, open).size)
        assertEquals(listOf(Edge(TerminalInputLabel(close), 0)), graph.getEdgesMatching(0, close))
        assertTrue(graph.hasCallLoop(0, true, 5))
        assertTrue(graph.hasCallLoop(0, false, 7))
        graph.removeVertex(0)
        assertFalse(graph.hasCallLoop(0, true, 5))
        assertFalse(graph.hasCallLoop(0, false, 7))
        assertFalse(graph.preferIndexedLookup(0))
    }

    private fun grammar(open: Term<String>, normal: Term<String>): RsmState {
        val s = Nonterminal("S")
        val s0 = RsmState(s, isStart = true)
        val s1 = RsmState(s)
        val s2 = RsmState(s, isFinal = true)
        s.startState = s0
        s0.addEdge(open, s1)
        s1.addEdge(normal, s2)
        val fictive = Nonterminal("fictive")
        val start = RsmState(fictive, isStart = true)
        val end = RsmState(fictive, isFinal = true)
        fictive.startState = start
        start.addEdge(s, end)
        return start
    }

    @Test
    fun symbolicSelfLoopMatchesMaterializedGraphWithoutEnumeratingOutgoingEdges() {
        val open = Term("op--5")
        val normal = Term("normal")
        val start = grammar(open, normal)
        val explicit = InputGraph<Int, TerminalInputLabel>()
        explicit.addStartVertex(0)
        explicit.addVertex(1)
        explicit.addEdge(0, TerminalInputLabel(open), 0)
        explicit.addEdge(0, TerminalInputLabel(normal), 1)

        val indexed = object : InputGraph<Int, TerminalInputLabel>(),
            ITerminalIndexedInputGraph<Int, TerminalInputLabel> {
            override fun getEdges(from: Int): MutableList<Edge<Int, TerminalInputLabel>> =
                error("symbolic graph must not enumerate all outgoing edges")

            override fun isFinal(vertex: Int): Boolean = vertex == 1

            override fun getEdgesMatching(from: Int, terminal: ITerminal): List<Edge<Int, TerminalInputLabel>> =
                when {
                    from == 0 && terminal == open -> listOf(Edge(TerminalInputLabel(open), 0))
                    from == 0 && terminal == normal -> listOf(Edge(TerminalInputLabel(normal), 1))
                    else -> emptyList()
                }
        }
        indexed.addStartVertex(0)
        indexed.addVertex(1)

        fun paths(g: InputGraph<Int, TerminalInputLabel>) =
            Gll.gll(start, g, reachabilityOnly = true).parse()
                .map { it.inputRange!!.from to it.inputRange!!.to }.toSet()
        assertEquals(setOf(0 to 1), paths(explicit))
        assertEquals(paths(explicit), paths(indexed))
    }

    @Test
    fun bitsetBackedCallLoopGraphMatchesMaterializedGraphAndPreservesMasks() {
        val open = Term("op--5")
        val normal = Term("normal")
        val start = grammar(open, normal)
        val explicit = InputGraph<Int, TerminalInputLabel>()
        explicit.addStartVertex(0)
        explicit.addVertex(1)
        explicit.addEdge(0, TerminalInputLabel(open), 0)
        explicit.addEdge(0, TerminalInputLabel(normal), 1)

        val compact = CallLoopInputGraph()
        compact.addStartVertex(0)
        compact.addVertex(1)
        compact.addEdge(0, TerminalInputLabel(normal), 1)
        val sites = BitSet().apply { set(5); set(9) }
        compact.addCallLoops(0, true, sites)
        sites.clear(5)
        compact.callSites(0, true).clear(9)

        assertTrue(compact.hasCallLoop(0, true, 5))
        assertTrue(compact.hasCallLoop(0, true, 9))
        assertFalse(compact.hasCallLoop(0, false, 5))
        assertFalse(compact.isFinal(0))
        assertTrue(compact.preferIndexedLookup(0))
        assertFalse(compact.preferIndexedLookup(1))
        val want = Gll.gll(start, explicit, reachabilityOnly = true).parse()
            .map { it.inputRange!!.from to it.inputRange!!.to }.toSet()
        val got = Gll.gll(start, compact, reachabilityOnly = true).parse()
            .map { it.inputRange!!.from to it.inputRange!!.to }.toSet()
        assertEquals(want, got)
        val previous = System.getProperty("ucfs.reach.intern")
        try {
            System.setProperty("ucfs.reach.intern", "false")
            val withoutGlobalInterning = Gll.gll(start, compact, reachabilityOnly = true).parse()
                .map { it.inputRange!!.from to it.inputRange!!.to }.toSet()
            assertEquals(want, withoutGlobalInterning)
        } finally {
            if (previous == null) System.clearProperty("ucfs.reach.intern")
            else System.setProperty("ucfs.reach.intern", previous)
        }
    }
}
