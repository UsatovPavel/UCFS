package parser.relation.returns

import org.junit.jupiter.api.Test
import org.ucfs.input.FiniteDomainTerminalSetInput
import org.ucfs.input.FiniteDomainTerminalSetMatcher
import org.ucfs.parser.Gll
import org.ucfs.input.relation.FiniteRelation
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.*

class RelationalReturnSetBoundaryTest {
    private fun tags() = BitSet().apply { set(0, 3) }
    private fun identity() = FiniteRelation.identity(tags())
    private val diagonal = setOf(0 to 0, 1 to 1, 2 to 2)
    private fun relation(vararg pairs: Pair<Int, Int>) = FiniteRelation.Builder().apply {
        pairs.forEach { (a, b) -> addRow(a, BitSet().apply { set(b) }) }
    }.build()

    private class Input(val vertices: Set<Int>) : FiniteDomainTerminalSetInput<Int> {
        val arcs = linkedMapOf<Pair<Int, ITerminal>, MutableList<Pair<Int, FiniteRelation>>>()
        var single = 0
        var union = 0
        var factories = 0
        var initialVisits = 0
        var busy = false
        var setBusy = false
        var guardSetDomain = false
        var onAdd: (ITerminal) -> Boolean = { true }
        var onStorageCost: (ITerminal) -> Long = { 1 }
        var onQuery: () -> Unit = {}
        val requested = arrayListOf<Set<ITerminal>>()
        fun arc(from: Int, label: String, to: Int, value: FiniteRelation): Input = apply {
            arcs.getOrPut(from to Term(label)) { arrayListOf() }.add(to to value)
        }
        override fun domain(vertex: Int): BitSet {
            check(!guardSetDomain || !setBusy) { "domain queried while set cursor is open" }
            require(vertex in vertices) { "undeclared endpoint $vertex" }
            return BitSet().apply { set(0, 3) }
        }
        private fun cursor(action: () -> Unit) {
            check(!busy) { "input cursor reentered" }
            busy = true
            try { action() } finally { busy = false }
        }
        override fun forEachMatching(vertex: Int, terminal: ITerminal,
                                     visit: (Int, FiniteRelation) -> Unit) {
            single++
            cursor {
                val found = arcs[vertex to terminal].orEmpty()
                if (terminal == Term("initial") && found.isNotEmpty()) initialVisits++
                found.forEach { (to, value) -> visit(to, value) }
            }
        }
        override fun newTerminalSetMatcher(): FiniteDomainTerminalSetMatcher<Int> {
            factories++
            return object : FiniteDomainTerminalSetMatcher<Int> {
                private val labels = linkedSetOf<ITerminal>()
                override fun contains(terminal: ITerminal) = terminal in labels
                override fun additionalStorageUnits(terminal: ITerminal) = onStorageCost(terminal)
                override fun add(terminal: ITerminal): Boolean {
                    check(!busy)
                    if (terminal in labels || !onAdd(terminal)) return false
                    return labels.add(terminal)
                }
                override fun forEachMatching(vertex: Int, visit: (Int, FiniteRelation) -> Unit) {
                    union++
                    requested.add(labels.toSet())
                    cursor {
                        setBusy = true
                        try {
                        onQuery()
                        val transfers = linkedMapOf<Int, FiniteRelation>()
                        for (label in labels) {
                            val found = arcs[vertex to label].orEmpty()
                            if (label == Term("initial") && found.isNotEmpty()) initialVisits++
                            for ((to, transfer) in found)
                                transfers[to] = (transfers[to] ?: FiniteRelation.EMPTY).union(transfer)
                        }
                        transfers.forEach { (to, value) -> visit(to, value) }
                        } finally { setBusy = false }
                    }
                }
            }
        }
    }

    private fun root(name: String): RsmState {
        val nt = Nonterminal(name)
        return RsmState(nt, isStart = true).also { nt.startState = it }
    }
    private fun child(): Nonterminal = Nonterminal("body").also {
        it.startState = RsmState(it, isStart = true).apply {
            addEdge(Term("body"), RsmState(it, isFinal = true))
        }
    }
    private fun returns(start: RsmState, child: Nonterminal, destination: RsmState, labels: List<String>) {
        for (label in labels) start.addEdge(child, RsmState(start.nonterminal).apply {
            addEdge(Term(label), destination)
        })
    }
    private fun parse(start: RsmState, input: Input, targets: Set<Int>) =
        Gll.gllWithRelations(start, input, setOf(0), targets).parse().mapValues { it.value.pairs().toSet() }
    private fun properties(values: Map<String, String>, action: () -> Unit) {
        val old = values.mapValues { System.getProperty(it.key) }
        try { values.forEach(System::setProperty); action() }
        finally { old.forEach { (k, v) -> if (v == null) System.clearProperty(k) else System.setProperty(k, v) } }
    }

    @Test fun lateBatchReplaysOldPopsUsingOnlyAddedLabels() {
        val start = root("late-return-set")
        val finish = RsmState(start.nonterminal, isFinal = true)
        val child = child()
        returns(start, child, finish, listOf("initial"))
        val delay = Nonterminal("nullable-delay").also {
            it.startState = RsmState(it, isStart = true, isFinal = true)
        }
        val late = RsmState(start.nonterminal)
        start.addEdge(delay, late)
        val labels = (0 until 128).map { "late$it" }
        returns(late, child, finish, labels)
        val input = Input(setOf(0) + (1..32) + (1001..1032))
        for (end in 1..32) {
            input.arc(0, "body", end, identity()).arc(end, "initial", end + 1000, identity())
            labels.forEach { input.arc(end, it, end + 1000, identity()) }
        }
        val expected = (1001..1032).associate { (0 to it) to diagonal }
        assertEquals(expected, parse(start, input, (1001..1032).toSet()))
        println("late-return-set single=${input.single} set=${input.union} initial=${input.initialVisits}")
        assertEquals(32, input.initialVisits, "old labels must not be replayed with newly added labels")
        assertTrue(input.requested.any { it.size == 128 }, "late contributions were never queried as one set")
        assertTrue(input.single + input.union <= 100, "late labels still multiply old completion lookups")
    }

    @Test fun primaryRecordsReplacePhysicalReturnSlots() {
        val start = root("primary-return-records")
        val finish = RsmState(start.nonterminal, isFinal = true)
        val labels = (0 until 32).map { "r$it" }
        returns(start, child(), finish, labels)
        val input = Input(setOf(0, 1, 2)).arc(0, "body", 1, identity())
        labels.forEach { input.arc(1, it, 2, identity()) }
        val parser = Gll.gllWithRelations(start, input, setOf(0), setOf(2))
        assertEquals(mapOf((0 to 2) to diagonal), parser.parse().mapValues { it.value.pairs().toSet() })
        assertEquals(1L, parser.stats.callerEdges, "eligible continuations must not retain the full per-state caller table")
    }

    @Test fun newEntryTagsSurviveGroupAndLabelQuotaRefusals() {
        val prefix = "ucfs.gll.relational.return-sets."
        for (limits in listOf(mapOf(prefix + "max-groups" to "0"), mapOf(prefix + "max-groups" to "1"),
                mapOf(prefix + "max-labels" to "0"), mapOf(prefix + "max-weight-words" to "0"))) {
            properties(limits) {
                val start = root("late-entry-tag")
                val call = RsmState(start.nonterminal)
                val d1 = RsmState(start.nonterminal)
                val d2 = RsmState(start.nonterminal)
                val finish = RsmState(start.nonterminal, isFinal = true)
                start.addEdge(Term("fast"), call); start.addEdge(Term("slow"), d1)
                d1.addEdge(Term("delay"), d2); d2.addEdge(Term("delay"), call)
                returns(call, child(), finish, listOf("return"))
                val input = Input(setOf(0, 1, 2, 3, 10, 11))
                    .arc(0, "fast", 1, relation(0 to 0)).arc(0, "slow", 10, relation(1 to 1))
                    .arc(10, "delay", 11, identity()).arc(11, "delay", 1, identity())
                    .arc(1, "body", 2, identity()).arc(2, "return", 3, relation(0 to 2, 1 to 0))
                assertEquals(mapOf((0 to 3) to setOf(0 to 2, 1 to 0)), parse(start, input, setOf(3)))
                if (limits.values.single() == "0") assertEquals(0, input.factories)
            }
        }
    }

    private fun basic(input: Input, middle: Boolean = false): RsmState {
        val start = root("basic-return-set")
        val finish = RsmState(start.nonterminal, isFinal = true)
        val after = if (middle) RsmState(start.nonterminal).apply { addEdge(Term("end"), finish) } else finish
        returns(start, child(), after, listOf("a", "b"))
        input.arc(0, "body", 1, identity()).arc(1, "a", 2, identity()).arc(1, "b", 2, identity())
        if (middle) input.arc(2, "end", 3, identity())
        return start
    }

    @Test fun declinedAddsKeepExactOverflow() {
        val input = Input(setOf(0, 1, 2)).apply { onAdd = { false } }
        assertEquals(mapOf((0 to 2) to diagonal), parse(basic(input), input, setOf(2)))
        assertTrue(input.factories > 0, "the provider's refusal path was never reached")
        assertEquals(0, input.union)
    }

    @Test fun anAddExceptionIsPropagatedWithoutRetry() {
        val failure = IllegalStateException("add witness")
        val input = Input(setOf(0, 1, 2)).apply { onAdd = { throw failure } }
        assertSame(failure, assertFailsWith<IllegalStateException> { parse(basic(input), input, setOf(2)) })
        assertEquals(1, input.factories)
    }

    @Test fun aSetQueryExceptionIsNotRetriedAsExactLookup() {
        val failure = IllegalStateException("set query witness")
        val input = Input(setOf(0, 1, 2)).apply { onQuery = { throw failure } }
        assertSame(failure, assertFailsWith<IllegalStateException> { parse(basic(input), input, setOf(2)) })
        assertEquals(1, input.union)
    }

    @Test fun emptyEndpointCallbacksRemainValidated() {
        val input = Input(setOf(0, 1, 2))
        val start = basic(input)
        input.arc(1, "a", 99, FiniteRelation.EMPTY)
        assertFailsWith<IllegalArgumentException> { parse(start, input, setOf(2)) }
    }

    @Test fun nonReentrantSetCursorClosesBeforeSuccessorLookahead() {
        val input = Input(setOf(0, 1, 2, 3))
        assertEquals(mapOf((0 to 3) to diagonal), parse(basic(input, true), input, setOf(3)))
        assertTrue(input.union > 0, "set cursor path was not reached")
    }

    // A fresh endpoint forces domain validation to consult the input rather than its cache.
    @Test fun setCursorClosesBeforeValidatingAFreshEndpoint() {
        val input = Input(setOf(0, 1, 2)).apply { guardSetDomain = true }
        assertEquals(mapOf((0 to 2) to diagonal), parse(basic(input), input, setOf(2)))
        assertTrue(input.union > 0)
    }

    @Test fun freshEmptyEndpointsAreValidatedAfterTheSetCursorCloses() {
        val input = Input(setOf(0, 1, 2)).apply { guardSetDomain = true }
        val start = basic(input)
        input.arc(1, "a", 99, FiniteRelation.EMPTY)
        assertFailsWith<IllegalArgumentException> { parse(start, input, setOf(2)) }
        assertTrue(input.union > 0)
    }

    @Test fun physicallyDifferentEqualDestinationsStaySeparate() {
        val start = root("equal-post-return-states")
        val finish = RsmState(start.nonterminal, isFinal = true)
        val first = RsmState(start.nonterminal, numId = 42).apply { addEdge(Term("p"), finish) }
        val second = RsmState(start.nonterminal, numId = 42).apply { addEdge(Term("q"), finish) }
        assertEquals(first, second); assertNotSame(first, second)
        val child = child()
        returns(start, child, first, listOf("r")); returns(start, child, second, listOf("r"))
        val input = Input(setOf(0, 1, 2, 3, 4)).arc(0, "body", 1, identity())
            .arc(1, "r", 2, identity()).arc(2, "p", 3, identity()).arc(2, "q", 4, identity())
        assertEquals(mapOf((0 to 3) to diagonal, (0 to 4) to diagonal), parse(start, input, setOf(3, 4)))
    }

    @Test fun acceptingNonterminalAndMultiTerminalReturnsKeepOrdinaryBehavior() {
        for (kind in listOf("final", "nt", "multi")) {
            val start = root("fallback-$kind")
            val finish = RsmState(start.nonterminal, isFinal = true)
            val after = RsmState(start.nonterminal, isFinal = kind == "final")
            start.addEdge(child(), after)
            after.addEdge(Term("r"), finish)
            if (kind == "nt") {
                val tail = Nonterminal("nullable-tail").also { it.startState = RsmState(it, isStart = true, isFinal = true) }
                after.addEdge(tail, finish)
            }
            if (kind == "multi") after.addEdge(Term("s"), finish)
            val input = Input(setOf(0, 1, 2, 3)).arc(0, "body", 1, identity())
                .arc(1, "r", 2, identity()).arc(1, "s", 3, identity())
            val targets = if (kind == "multi") setOf(2, 3) else setOf(1, 2)
            assertEquals(targets.associate { (0 to it) to diagonal }, parse(start, input, targets))
            assertEquals(0, input.factories)
        }
    }

    @Test fun aFullGroupRetainsCoveredLabelsWithoutCreatingOverflowDuplicates() {
        val prefix = "ucfs.gll.relational.return-sets."
        properties(mapOf(prefix + "max-groups" to "1", prefix + "max-labels" to "1",
                prefix + "max-weight-words" to "1")) {
            val start = root("covered-at-quota")
            returns(start, child(), RsmState(start.nonterminal, isFinal = true), listOf("r", "r"))
            val input = Input(setOf(0, 1, 2)).arc(0, "body", 1, identity()).arc(1, "r", 2, identity())
            val parser = Gll.gllWithRelations(start, input, setOf(0), setOf(2))
            assertEquals(mapOf((0 to 2) to diagonal), parser.parse().mapValues { it.value.pairs().toSet() })
            assertEquals(1L, parser.returnGroupStats.groups)
            assertEquals(1L, parser.returnGroupStats.labelMemberships)
            assertEquals(0L, parser.returnGroupStats.overflowRecords)
            assertEquals(0L, parser.returnGroupStats.regularCallerRecords)
        }
    }

    @Test fun partialAdmissionPreservesDistinctTargetsInBothGroupAndOverflow() {
        val prefix = "ucfs.gll.relational.return-sets."
        for (kind in listOf("quota", "decline-first", "decline-second")) {
            properties(if (kind == "quota") mapOf(prefix + "max-labels" to "1") else emptyMap()) {
                val input = Input(setOf(0, 1, 2, 3))
                val start = basic(input)
                input.arcs[1 to Term("b")] = arrayListOf(3 to identity())
                input.onAdd = { terminal -> when (kind) {
                    "decline-first" -> terminal != Term("a")
                    "decline-second" -> terminal != Term("b")
                    else -> true
                } }
                val parser = Gll.gllWithRelations(start, input, setOf(0), setOf(2, 3))
                assertEquals(mapOf((0 to 2) to diagonal, (0 to 3) to diagonal),
                    parser.parse().mapValues { it.value.pairs().toSet() })
                assertEquals(1L, parser.returnGroupStats.groups)
                assertEquals(1L, parser.returnGroupStats.labelMemberships)
                assertEquals(1L, parser.returnGroupStats.overflowRecords)
                assertEquals(0L, parser.returnGroupStats.regularCallerRecords)
            }
        }
    }

    @Test fun temporaryHistoryMatcherRefusalReplaysItsUnadmittedLabelExactly() {
        val start = root("temporary-matcher-refusal")
        val finish = RsmState(start.nonterminal, isFinal = true)
        val child = child()
        returns(start, child, finish, listOf("initial"))
        val delay = Nonterminal("temporary-delay").also {
            it.startState = RsmState(it, isStart = true, isFinal = true)
        }
        val late = RsmState(start.nonterminal)
        start.addEdge(delay, late)
        returns(late, child, finish, listOf("a", "b"))
        val input = Input(setOf(0, 1, 10, 11, 12)).arc(0, "body", 1, identity())
            .arc(1, "initial", 10, identity()).arc(1, "a", 11, identity()).arc(1, "b", 12, identity())
        input.onAdd = { terminal -> input.factories != 2 || terminal != Term("b") }
        assertEquals(setOf(10, 11, 12).associate { (0 to it) to diagonal }, parse(start, input, setOf(10, 11, 12)))
        assertEquals(2, input.factories)
        assertEquals(1, input.initialVisits)
        assertTrue(input.requested.any { it == setOf(Term("a")) })
    }

    @Test fun freePackedMembersCanBeAddedAtAFullStorageBudget() {
        properties(mapOf("ucfs.gll.relational.return-sets.max-matcher-units" to "1")) {
            val start = root("packed-members-at-budget")
            returns(start, child(), RsmState(start.nonterminal, isFinal = true), listOf("a", "b", "c"))
            val input = Input(setOf(0, 1, 2, 3, 4)).arc(0, "body", 1, identity())
                .arc(1, "a", 2, identity()).arc(1, "b", 3, identity()).arc(1, "c", 4, identity())
            input.onStorageCost = { terminal -> if (terminal == Term("b")) 0 else 1 }
            val parser = Gll.gllWithRelations(start, input, setOf(0), setOf(2, 3, 4))
            assertEquals(setOf(2, 3, 4).associate { (0 to it) to diagonal },
                parser.parse().mapValues { it.value.pairs().toSet() })
            assertEquals(2L, parser.returnGroupStats.labelMemberships)
            assertEquals(1L, parser.returnGroupStats.matcherStorageUnits)
            assertEquals(1L, parser.returnGroupStats.overflowRecords)
        }
    }
}
