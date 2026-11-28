package parser.relation.returns

import org.junit.jupiter.api.Test
import org.ucfs.input.FiniteDomainInput
import org.ucfs.input.FiniteDomainTerminalIndex
import org.ucfs.parser.Gll
import org.ucfs.input.relation.FiniteRelation
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.random.Random

class RelationalTerminalIndexTest {
    private fun tags(vararg values: Int) = BitSet().apply { values.forEach(::set) }
    private fun identity(vararg values: Int) = FiniteRelation.identity(tags(*values))
    private data class Arc(val from: Int, val label: ITerminal, val to: Int, val value: FiniteRelation)

    /** One cursor shared by label discovery and exact matching; nested calls are invalid. */
    private class Graph(val domains: List<BitSet>, arcs: List<Arc>, val preferIndex: Boolean = true) :
        FiniteDomainTerminalIndex<Int> {
        val arcs = arcs.toMutableList()
        var requests = 0
        var enumerations = 0
        private var active = false
        override fun domain(vertex: Int): BitSet {
            require(vertex in domains.indices) { "unknown input vertex $vertex" }
            return domains[vertex].clone() as BitSet
        }
        override fun preferTerminalEnumeration(vertex: Int, terminalCount: Int) = preferIndex
        override fun forEachTerminal(vertex: Int, visit: (ITerminal) -> Unit) {
            check(preferIndex) { "source declined terminal enumeration" }
            check(!active) { "input cursor already in use" }
            active = true
            enumerations++
            try {
                // An over-approximate index may also include labels absent from this RSM.
                val candidates = arcs.filter { it.from == vertex }.map { it.label }.distinct() +
                    Term("outside-this-rsm")
                candidates.forEach(visit)
            } finally { active = false }
        }
        override fun forEachMatching(vertex: Int, terminal: ITerminal,
                                     visit: (Int, FiniteRelation) -> Unit) {
            check(!active) { "input cursor already in use" }
            active = true
            requests++
            try {
                for (arc in arcs) if (arc.from == vertex && arc.label == terminal)
                    visit(arc.to, arc.value)
            } finally { active = false }
        }
    }

    private fun start(): RsmState {
        val nt = Nonterminal("indexed-relational-shift")
        return RsmState(nt, isStart = true, isFinal = true).also { nt.startState = it }
    }
    private fun solve(start: RsmState, graph: Graph, targets: Set<Int>) =
        Gll.gllWithRelations(start, graph, setOf(0), targets).parse()
            .mapValues { it.value.pairs().toSet() }

    // Break caught: one exact input query for every absent RSM label, even with a useful index.
    @Test fun largeRsmAlphabetDoesNotRequestEveryAbsentTerminal() {
        val start = start()
        val finish = RsmState(start.nonterminal, isFinal = true)
        repeat(1024) { start.addEdge(Term("missing$it"), finish) }
        start.addEdge(Term("hit"), finish)
        val graph = Graph(List(2) { tags(0, 1) }, listOf(Arc(0, Term("hit"), 1, identity(0, 1))))
        assertEquals(mapOf((0 to 1) to setOf(0 to 0, 1 to 1)), solve(start, graph, setOf(1)))
        assertTrue(graph.requests <= 2,
            "the terminal candidate index should avoid empty exact queries: ${graph.requests}")
        assertTrue(graph.enumerations > 0)
        println("terminal-index cost: exact-requests=${graph.requests}; label-enumerations=${graph.enumerations}")
    }

    // Break caught: a set or single destination loses one of two physically different RSM edges.
    @Test fun sameLabelRetainsEveryPhysicalDestinationAndItsTagPairs() {
        val start = start()
        val left = RsmState(start.nonterminal, numId = 77)
        val right = RsmState(start.nonterminal, numId = 77)
        val finish = RsmState(start.nonterminal, isFinal = true)
        assertEquals(left, right)
        assertTrue(left !== right)
        start.addEdge(Term("hit"), left)
        start.addEdge(Term("hit"), right)
        left.addEdge(Term("a"), finish)
        right.addEdge(Term("b"), finish)
        val graph = Graph(List(4) { tags(0, 1) }, listOf(
            Arc(0, Term("hit"), 1, identity(0, 1)),
            Arc(1, Term("a"), 2, identity(0)), Arc(1, Term("b"), 3, identity(1))))
        assertEquals(mapOf((0 to 2) to setOf(0 to 0), (0 to 3) to setOf(1 to 1)),
            solve(start, graph, setOf(2, 3)))
    }

    private object SameText : ITerminal {
        override fun toString() = "hit"
        override fun getComparator(): Comparator<ITerminal> =
            compareBy({ it.javaClass.name }, { it.toString() })
    }

    // Break caught: using toString instead of terminal equality accepts another symbol's path.
    @Test fun equalTerminalTextDoesNotMakeDifferentSymbolsMatch() {
        val start = start()
        val bad = RsmState(start.nonterminal)
        val good = RsmState(start.nonterminal)
        val finish = RsmState(start.nonterminal, isFinal = true)
        start.addEdge(SameText, bad)
        start.addEdge(Term("hit"), good)
        bad.addEdge(Term("bad-tail"), finish)
        good.addEdge(Term("good-tail"), finish)
        val graph = Graph(List(4) { tags(0) }, listOf(
            Arc(0, Term("hit"), 1, identity(0)),
            Arc(1, Term("bad-tail"), 2, identity(0)),
            Arc(1, Term("good-tail"), 3, identity(0))))
        assertEquals(mapOf((0 to 3) to setOf(0 to 0)), solve(start, graph, setOf(2, 3)))
    }

    // Break caught: forcing a costly outgoing enumeration despite the provider's preference.
    @Test fun providerCanKeepOrdinaryExactMatching() {
        val start = start()
        val finish = RsmState(start.nonterminal, isFinal = true)
        start.addEdge(Term("missing"), finish)
        start.addEdge(Term("hit"), finish)
        val graph = Graph(List(2) { tags(0) }, listOf(Arc(0, Term("hit"), 1, identity(0))),
            preferIndex = false)
        assertEquals(mapOf((0 to 1) to setOf(0 to 0)), solve(start, graph, setOf(1)))
        assertEquals(0, graph.enumerations)
    }

    // Break caught: retaining the input's old label candidates across independent parses.
    @Test fun freshParseObservesChangedInputLabels() {
        val start = start()
        val finish = RsmState(start.nonterminal, isFinal = true)
        start.addEdge(Term("a"), finish)
        start.addEdge(Term("b"), finish)
        val graph = Graph(List(3) { tags(0) }, listOf(Arc(0, Term("a"), 1, identity(0))))
        val parser = Gll.gllWithRelations(start, graph, setOf(0), setOf(1, 2))
        assertEquals(mapOf((0 to 1) to setOf(0 to 0)), parser.parse().mapValues { it.value.pairs().toSet() })
        graph.arcs.clear()
        graph.arcs.add(Arc(0, Term("b"), 2, identity(0)))
        assertEquals(mapOf((0 to 2) to setOf(0 to 0)), parser.parse().mapValues { it.value.pairs().toSet() })
    }

    // Break caught: discarding an EMPTY transfer before validating its declared endpoint.
    @Test fun indexedMatchingDoesNotHideAnInvalidEmptyTransferEndpoint() {
        val start = start()
        val finish = RsmState(start.nonterminal, isFinal = true)
        start.addEdge(Term("hit"), finish)
        start.addEdge(Term("missing"), finish)
        val graph = Graph(List(2) { tags(0) },
            listOf(Arc(0, Term("hit"), 999, FiniteRelation.EMPTY)))
        assertFailsWith<IllegalArgumentException> { solve(start, graph, setOf(1)) }
    }

    // Break caught: indexed shifts lose correlations or a nullable/recursive continuation.
    @Test fun indexedRecursiveParsesMatchTheUnindexedPathAcrossSeededGraphs() {
        val random = Random(20261125)
        repeat(40) { case ->
            val start = start()
            val finish = RsmState(start.nonterminal, isFinal = true)
            val middle = RsmState(start.nonterminal)
            val child = Nonterminal("indexed-recursive-child")
            val childStart = RsmState(child, isStart = true, isFinal = true).also { child.startState = it }
            val childEnd = RsmState(child, isFinal = true)
            start.addEdge(Term("a"), finish)
            start.addEdge(Term("b"), middle)
            start.addEdge(child, finish)
            middle.addEdge(Term("c"), finish)
            middle.addEdge(Term("a"), start)
            childStart.addEdge(Term("b"), childStart)
            childStart.addEdge(Term("c"), childEnd)
            childStart.addEdge(start.nonterminal, childEnd)
            val n = 3 + random.nextInt(3)
            val labels = listOf("a", "b", "c", "noise")
            val arcs = List(12) {
                val value = FiniteRelation.Builder().apply {
                    addRow(random.nextInt(3), tags(random.nextInt(3)))
                }.build()
                Arc(random.nextInt(n), Term(labels[random.nextInt(labels.size)]), random.nextInt(n), value)
            } + Arc(0, Term("a"), 1, identity(0))
            val graph = Graph(List(n) { tags(0, 1, 2) }, arcs)
            // The parent interface deliberately hides the optional capability for the reference.
            val ordinary = object : FiniteDomainInput<Int> by graph {}
            val targets = (0 until n).toSet()
            val expected = Gll.gllWithRelations(start, ordinary, setOf(0), targets).parse()
                .mapValues { it.value.pairs().toSet() }
            assertTrue((0 to 0) in expected[0 to 1].orEmpty(), "literal control case $case")
            assertEquals(expected, solve(start, graph, targets), "indexed recursive case $case")
        }
    }
}
