package parser.relation.contract

import org.junit.jupiter.api.Test
import org.ucfs.input.FiniteDomainInput
import org.ucfs.input.FiniteDomainTerminalSetInput
import org.ucfs.input.FiniteDomainTerminalSetMatcher
import org.ucfs.input.Edge
import org.ucfs.input.IInputGraph
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.input.relation.FiniteRelation
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** General RSM/GSS relation recognition checked against the independent scalar-product GLL. */
class RelationalGllTest {
    private fun tags(vararg values: Int) = BitSet().apply { values.forEach(::set) }
    private fun relation(vararg pairs: Pair<Int, Int>): FiniteRelation =
        FiniteRelation.Builder().also { builder ->
            pairs.forEach { (from, to) -> builder.addRow(from, tags(to)) }
        }.build()

    private data class Arc(val from: Int, val terminal: ITerminal, val to: Int, val relation: FiniteRelation)
    private class FiniteGraph(val domains: List<BitSet>, val arcs: List<Arc>) : FiniteDomainInput<Int> {
        override fun domain(vertex: Int): BitSet = domains[vertex].clone() as BitSet
        override fun forEachMatching(vertex: Int, terminal: ITerminal, visit: (Int, FiniteRelation) -> Unit) {
            arcs.filter { it.from == vertex && it.terminal == terminal }.forEach { visit(it.to, it.relation) }
        }
    }

    private fun box(name: String, nullable: Boolean = false): RsmState {
        val nt = Nonterminal(name)
        return RsmState(nt, isStart = true, isFinal = nullable).also { nt.startState = it }
    }
    private fun root(start: RsmState): RsmState = box("root").also {
        it.addEdge(start.nonterminal, RsmState(it.nonterminal, isFinal = true))
    }
    private fun solve(start: RsmState, graph: FiniteGraph, sources: Set<Int> = setOf(0)):
            Map<Pair<Int, Int>, Set<Pair<Int, Int>>> {
        val expected = Gll.gllWithRelations(root(start), graph, sources, graph.domains.indices.toSet()).parse()
            .mapValues { it.value.pairs().toSet() }
        val grouped = object : FiniteDomainTerminalSetInput<Int>, FiniteDomainInput<Int> by graph {
            override fun newTerminalSetMatcher() = object : FiniteDomainTerminalSetMatcher<Int> {
                val labels = linkedSetOf<ITerminal>()
                override fun contains(terminal: ITerminal) = terminal in labels
                override fun add(terminal: ITerminal) = labels.add(terminal)
                override fun forEachMatching(vertex: Int, visit: (Int, FiniteRelation) -> Unit) {
                    for (label in labels) graph.forEachMatching(vertex, label, visit)
                }
            }
        }
        val prefix = "ucfs.gll.relational.return-sets."
        val configurations = listOf(emptyMap(), mapOf(prefix + "max-groups" to "0"),
            mapOf(prefix + "max-groups" to "1", prefix + "max-labels" to "1", prefix + "max-weight-words" to "1"))
        for (configuration in configurations) {
            val old = configuration.mapValues { System.getProperty(it.key) }
            try {
                configuration.forEach { (k, v) -> System.setProperty(k, v) }
                val actual = Gll.gllWithRelations(root(start), grouped, sources, graph.domains.indices.toSet()).parse()
                    .mapValues { it.value.pairs().toSet() }
                assertEquals(expected, actual, "grouped configuration $configuration")
            } finally {
                old.forEach { (k, v) -> if (v == null) System.clearProperty(k) else System.setProperty(k, v) }
            }
        }
        return expected
    }

    /** Independent representation expansion; the baseline parser is the real existing UCFS GLL. */
    private fun scalarProduct(start: RsmState, graph: FiniteGraph, sources: Set<Int> = setOf(0), indexed: Boolean = false):
            Map<Pair<Int, Int>, Set<Pair<Int, Int>>> {
        val product = InputGraph<Pair<Int, Int>, TerminalInputLabel>()
        for ((vertex, domain) in graph.domains.withIndex()) {
            var tag = domain.nextSetBit(0)
            while (tag >= 0) {
                if (vertex in sources) product.addStartVertex(vertex to tag)
                else product.addVertex(vertex to tag)
                tag = domain.nextSetBit(tag + 1)
            }
        }
        for (arc in graph.arcs) for ((from, to) in arc.relation.pairs()) {
            if (graph.domains[arc.from][from] && graph.domains[arc.to][to])
                product.addEdge(arc.from to from, TerminalInputLabel(arc.terminal), arc.to to to)
        }
        val input: IInputGraph<Pair<Int, Int>, TerminalInputLabel> = if (!indexed) product else
            object : ITerminalIndexedInputGraph<Pair<Int, Int>, TerminalInputLabel>,
                IInputGraph<Pair<Int, Int>, TerminalInputLabel> by product {
                override fun getEdgesMatching(from: Pair<Int, Int>, terminal: ITerminal):
                        List<Edge<Pair<Int, Int>, TerminalInputLabel>> =
                    product.getEdges(from).filter { it.label.terminal == terminal }
            }
        val actual = Gll.gll(root(start), input, reachabilityOnly = true).parse()
        val result = HashMap<Pair<Int, Int>, MutableSet<Pair<Int, Int>>>()
        for (answer in actual) {
            val range = answer.inputRange!!
            result.getOrPut(range.from.first to range.to.first) { HashSet() }
                .add(range.from.second to range.to.second)
        }
        return result
    }

    private fun collisionInput() = FiniteGraph(List(4) { tags(0, 1) }, listOf(
        Arc(0, Term("a"), 1, relation(0 to 0)), Arc(0, Term("b"), 1, relation(1 to 1)),
        Arc(1, Term("c"), 2, relation(0 to 0, 1 to 1)),
        Arc(1, Term("d"), 3, relation(0 to 0, 1 to 1))))

    private fun assertCollisionAnswers(start: RsmState) {
        val expected = mapOf((0 to 2) to setOf(0 to 0), (0 to 3) to setOf(1 to 1))
        assertEquals(expected, scalarProduct(start, collisionInput()))
        assertEquals(expected, solve(start, collisionInput()))
    }

    @Test fun valueEqualPhysicalDescriptorSlotsKeepTheirOwnTaggedContinuations() {
        val start = box("collision-descriptor")
        val p = RsmState(start.nonterminal, numId = 77)
        val q = RsmState(start.nonterminal, numId = 77)
        assertEquals(p, q); assertTrue(p !== q)
        start.addEdge(Term("a"), p); start.addEdge(Term("b"), q)
        val c = box("C"); c.addEdge(Term("c"), RsmState(c.nonterminal, isFinal = true))
        val d = box("D"); d.addEdge(Term("d"), RsmState(d.nonterminal, isFinal = true))
        val end = RsmState(start.nonterminal, isFinal = true)
        p.addEdge(c.nonterminal, end); q.addEdge(d.nonterminal, end)
        assertCollisionAnswers(start)
    }

    @Test fun valueEqualPhysicalCallerReturnSlotsKeepTheirOwnTaggedContinuations() {
        val start = box("collision-callers")
        val p = RsmState(start.nonterminal); val q = RsmState(start.nonterminal)
        start.addEdge(Term("a"), p); start.addEdge(Term("b"), q)
        val left = RsmState(start.nonterminal, numId = 77)
        val right = RsmState(start.nonterminal, numId = 77)
        assertEquals(left, right); assertTrue(left !== right)
        val child = box("nullable-child", nullable = true)
        p.addEdge(child.nonterminal, left); q.addEdge(child.nonterminal, right)
        val end = RsmState(start.nonterminal, isFinal = true)
        left.addEdge(Term("c"), end); right.addEdge(Term("d"), end)
        assertCollisionAnswers(start)
    }

    @Test fun valueEqualPhysicalInvocationEntriesKeepTheirOwnTaggedBodies() {
        val start = box("collision-invocations")
        val p = RsmState(start.nonterminal); val q = RsmState(start.nonterminal)
        start.addEdge(Term("a"), p); start.addEdge(Term("b"), q)
        val left = box("same-name"); val right = box("same-name")
        assertEquals(left, right); assertTrue(left !== right)
        left.addEdge(Term("c"), RsmState(left.nonterminal, isFinal = true))
        right.addEdge(Term("d"), RsmState(right.nonterminal, isFinal = true))
        val end = RsmState(start.nonterminal, isFinal = true)
        p.addEdge(left.nonterminal, end); q.addEdge(right.nonterminal, end)
        assertCollisionAnswers(start)
    }

    @Test fun duplicateTerminalAlternativesRequireTheIndexedScalarOracle() {
        val start = box("nondeterministic")
        start.addEdge(Term("n"), RsmState(start.nonterminal))
        start.addEdge(Term("n"), RsmState(start.nonterminal, isFinal = true))
        val graph = FiniteGraph(List(2) { tags(0) }, listOf(Arc(0, Term("n"), 1, relation(0 to 0))))
        val expected = mapOf((0 to 1) to setOf(0 to 0))
        // Legacy ordinary lookup intentionally chooses the first transition; indexed explores all.
        assertEquals(emptyMap(), scalarProduct(start, graph))
        assertEquals(expected, scalarProduct(start, graph, indexed = true))
        assertEquals(expected, solve(start, graph))
    }

    @Test fun terminalCompositionDoesNotForgetWhichEntryTagLedToTheCurrentTag() {
        val start = box("S")
        val afterA = RsmState(start.nonterminal)
        start.addEdge(Term("a"), afterA)
        afterA.addEdge(Term("b"), RsmState(start.nonterminal, isFinal = true))
        val graph = FiniteGraph(listOf(tags(0, 1), tags(0, 1), tags(0)), listOf(
            Arc(0, Term("a"), 1, relation(0 to 1, 1 to 0)),
            Arc(1, Term("b"), 2, relation(0 to 0))))
        val expected = mapOf((0 to 2) to setOf(1 to 0))
        assertEquals(expected, scalarProduct(start, graph))
        assertEquals(expected, solve(start, graph))
    }

    @Test fun oldNullableCompletionAndLaterCallerStillCompose() {
        val start = box("S")
        val child = box("C", nullable = true)
        val early = RsmState(start.nonterminal)
        start.addEdge(child.nonterminal, early)
        early.addEdge(Term("t"), RsmState(start.nonterminal, isFinal = true))
        var state = start
        for (name in listOf("p", "q", "r")) {
            val next = RsmState(start.nonterminal); state.addEdge(Term(name), next); state = next
        }
        val late = RsmState(start.nonterminal)
        state.addEdge(child.nonterminal, late)
        late.addEdge(Term("u"), RsmState(start.nonterminal, isFinal = true))
        val identity = relation(0 to 0)
        val graph = FiniteGraph(List(3) { tags(0) },
            listOf("p", "q", "r").map { Arc(0, Term(it), 0, identity) } + listOf(
                Arc(0, Term("t"), 1, identity), Arc(0, Term("u"), 2, identity)))
        val expected = mapOf((0 to 1) to setOf(0 to 0), (0 to 2) to setOf(0 to 0))
        assertEquals(expected, scalarProduct(start, graph))
        assertEquals(expected, solve(start, graph))
    }

    @Test fun aSharedCalleeCanAcquireANewEntryTagAfterItsFirstPop() {
        val start = box("S"); val child = box("C", nullable = true)
        val early = RsmState(start.nonterminal); start.addEdge(Term("a"), early)
        val earlyReturn = RsmState(start.nonterminal); early.addEdge(child.nonterminal, earlyReturn)
        earlyReturn.addEdge(Term("b"), RsmState(start.nonterminal, isFinal = true))
        var state = start
        for (name in listOf("c", "d", "e")) {
            val next = RsmState(start.nonterminal); state.addEdge(Term(name), next); state = next
        }
        val lateReturn = RsmState(start.nonterminal); state.addEdge(child.nonterminal, lateReturn)
        lateReturn.addEdge(Term("f"), RsmState(start.nonterminal, isFinal = true))
        val graph = FiniteGraph(List(3) { tags(0, 1) }, listOf(
            Arc(0, Term("a"), 0, relation(0 to 0)), Arc(0, Term("b"), 1, relation(0 to 0)),
            Arc(0, Term("c"), 0, relation(1 to 1)), Arc(0, Term("d"), 0, relation(1 to 1)),
            Arc(0, Term("e"), 0, relation(1 to 1)), Arc(0, Term("f"), 2, relation(1 to 1))))
        val expected = mapOf((0 to 1) to setOf(0 to 0), (0 to 2) to setOf(1 to 1))
        assertEquals(expected, scalarProduct(start, graph))
        assertEquals(expected, solve(start, graph))
    }

    @Test fun mutuallyRecursiveBoxesAndNullableFinalStatesSaturateACyclicGraph() {
        val start = box("S", nullable = true); val a = box("A"); val b = box("B")
        start.addEdge(a.nonterminal, start)
        a.addEdge(b.nonterminal, RsmState(a.nonterminal, isFinal = true))
        b.addEdge(a.nonterminal, RsmState(b.nonterminal, isFinal = true))
        b.addEdge(Term("x"), RsmState(b.nonterminal, isFinal = true))
        val graph = FiniteGraph(List(3) { tags(0) }, listOf(
            Arc(0, Term("x"), 1, relation(0 to 0)), Arc(1, Term("x"), 2, relation(0 to 0)),
            Arc(2, Term("x"), 2, relation(0 to 0))))
        val expected = mapOf((0 to 0) to setOf(0 to 0), (0 to 1) to setOf(0 to 0),
            (0 to 2) to setOf(0 to 0))
        assertEquals(expected, scalarProduct(start, graph))
        assertEquals(expected, solve(start, graph))
    }

    @Test fun emptyLogicalSourceDoesNotManufactureAnEpsilonTag() {
        val start = box("S", nullable = true)
        val graph = FiniteGraph(listOf(tags(), tags(0)), emptyList())
        assertEquals(emptyMap(), solve(start, graph, setOf(0)))
        assertEquals(mapOf((1 to 1) to setOf(0 to 0)), solve(start, graph, setOf(0, 1)))
    }

    @Test fun reusingParserDoesNotRetainEarlierResultsOrSuppressedPendingDeltas() {
        val start = box("S"); start.addEdge(Term("a"), RsmState(start.nonterminal, isFinal = true))
        val arcs = mutableListOf(Arc(0, Term("a"), 1, relation(0 to 1)))
        val graph = FiniteGraph(listOf(tags(0, 1), tags(0, 1)), arcs)
        val parser = Gll.gllWithRelations(root(start), graph, setOf(0), setOf(1))
        val first = parser.parse().mapValues { it.value.pairs().toSet() }
        // The input is stable within each parse; a subsequent parse must snapshot a fresh context.
        arcs.clear(); arcs.add(Arc(0, Term("a"), 1, relation(1 to 0)))
        val second = parser.parse().mapValues { it.value.pairs().toSet() }
        assertEquals(mapOf((0 to 1) to setOf(0 to 1)), first)
        assertEquals(mapOf((0 to 1) to setOf(1 to 0)), second)
    }

    @Test fun callReturnCompositionRetainsEachParentAndItsEntryCorrelation() {
        val start = box("S"); val child = box("C")
        val afterA = RsmState(start.nonterminal); start.addEdge(Term("a"), afterA)
        val afterC = RsmState(start.nonterminal); afterA.addEdge(child.nonterminal, afterC)
        afterC.addEdge(Term("b"), RsmState(start.nonterminal, isFinal = true))
        child.addEdge(Term("d"), RsmState(child.nonterminal, isFinal = true))
        val graph = FiniteGraph(listOf(tags(0, 1), tags(0, 1), tags(1, 2), tags(2), tags(0)), listOf(
            Arc(0, Term("a"), 1, relation(0 to 1, 1 to 0)),
            Arc(4, Term("a"), 1, relation(0 to 0)),
            Arc(1, Term("d"), 2, relation(0 to 2, 1 to 1)),
            Arc(2, Term("b"), 3, relation(2 to 2))))
        val expected = mapOf((0 to 3) to setOf(1 to 2), (4 to 3) to setOf(0 to 2))
        assertEquals(expected, scalarProduct(start, graph, setOf(0, 4)))
        assertEquals(expected, solve(start, graph, setOf(0, 4)))
    }

    @Test fun seededGraphsMatchActualScalarGllForRecursiveRsmFamilies() {
        val random = Random(20261125)
        repeat(45) { case ->
            val start = box("S", nullable = true)
            start.addEdge(Term("c"), start)
            when (case % 3) {
                0 -> {
                    val opened = RsmState(start.nonterminal); start.addEdge(Term("a"), opened)
                    val returned = RsmState(start.nonterminal); opened.addEdge(start.nonterminal, returned)
                    returned.addEdge(Term("b"), start)
                }
                1 -> {
                    start.addEdge(Term("a"), start)
                    val b = box("B")
                    val returned = RsmState(b.nonterminal); b.addEdge(start.nonterminal, returned)
                    returned.addEdge(Term("b"), RsmState(b.nonterminal, isFinal = true))
                    start.addEdge(b.nonterminal, start)
                }
                else -> {
                    val a = box("A"); val c = box("C")
                    start.addEdge(a.nonterminal, start)
                    a.addEdge(Term("a"), RsmState(a.nonterminal, isFinal = true))
                    val afterB = RsmState(a.nonterminal); a.addEdge(Term("b"), afterB)
                    afterB.addEdge(c.nonterminal, RsmState(a.nonterminal, isFinal = true))
                    c.addEdge(Term("c"), RsmState(c.nonterminal, isFinal = true))
                    c.addEdge(a.nonterminal, RsmState(c.nonterminal, isFinal = true))
                }
            }
            val domains = List(4) { vertex -> BitSet().apply {
                repeat(3) { if (random.nextBoolean()) set(it) }
                if (vertex <= 1) set(0)
            } }
            val arcs = ArrayList<Arc>()
            for (from in 0..3) for (to in 0..3) for (label in listOf("a", "b", "c")) {
                val builder = FiniteRelation.Builder()
                for (source in 0..2) for (target in 0..2) {
                    if (domains[from][source] && domains[to][target] && random.nextInt(5) == 0)
                        builder.addRow(source, tags(target))
                }
                val transfer = builder.build()
                if (!transfer.isEmpty) arcs.add(Arc(from, Term(label), to, transfer))
            }
            arcs.add(Arc(0, Term("c"), 1, relation(0 to 0)))
            val graph = FiniteGraph(domains, arcs)
            val expected = scalarProduct(start, graph, setOf(0, 2))
            assertTrue((0 to 0) in expected.getValue(0 to 1), "nonempty control lost in case $case")
            assertEquals(expected, solve(start, graph, setOf(0, 2)), "case $case")
        }
    }

    @Test fun manyTagsShareStructuralGllKeysInsteadOfCreatingTypedPositions() {
        val start = box("S"); start.addEdge(Term("a"), RsmState(start.nonterminal, isFinal = true))
        val domain = BitSet().apply { set(0, 5000) }
        val graph = FiniteGraph(listOf(domain, domain), listOf(
            Arc(0, Term("a"), 1, FiniteRelation.identity(domain))))
        val parser = Gll.gllWithRelations(root(start), graph, setOf(0), setOf(1))
        val result = parser.parse().getValue(0 to 1)
        assertEquals(5000, result.pairs().count())
        assertTrue(result.pairs().all { (from, to) -> from == to })
        assertTrue(parser.stats.gssNodes <= 4, "typed GSS nodes were materialized: ${parser.stats}")
        assertTrue(parser.stats.descriptorKeys <= 8, "one descriptor per tag was materialized: ${parser.stats}")
    }
}
