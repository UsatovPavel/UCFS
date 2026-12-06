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

/** Literal semantic boundaries for indexed GLL return delivery. */
class RelationalReturnLabelIndexBoundaryTest {
    private fun relation(vararg pairs: Pair<Int, Int>): FiniteRelation {
        val b = FiniteRelation.Builder()
        pairs.forEach { (a, z) -> b.addRow(a, BitSet().apply { set(z) }) }
        return b.build()
    }
    private fun identity() = relation(0 to 0, 1 to 1)
    private data class Arc(val from: Int, val label: String, val to: Int, val value: FiniteRelation)
    private class CursorInput(
        private val valid: Set<Int>, private val arcs: List<Arc>, private val enumerate: Boolean = true,
    ) : FiniteDomainTerminalIndex<Int> {
        private var busy = false
        override fun domain(vertex: Int): BitSet {
            require(vertex in valid) { "outside finite input" }
            return BitSet().apply { set(0); set(1) }
        }
        override fun preferTerminalEnumeration(vertex: Int, terminalCount: Int) =
            enumerate && terminalCount > 1
        private inline fun cursor(action: () -> Unit) {
            check(!busy) { "input cursor reentered" }
            busy = true
            try { action() } finally { busy = false }
        }
        override fun forEachTerminal(vertex: Int, visit: (ITerminal) -> Unit) {
            check(enumerate) { "declined candidate enumeration was called" }
            cursor { arcs.filter { it.from == vertex }.map { it.label }.distinct().forEach { visit(Term(it)) } }
        }
        override fun forEachMatching(vertex: Int, terminal: ITerminal,
                                     visit: (Int, FiniteRelation) -> Unit) {
            cursor { arcs.forEach { if (it.from == vertex && terminal == Term(it.label)) visit(it.to, it.value) } }
        }
    }
    private data class Fixture(val start: RsmState, val input: FiniteDomainInput<Int>, val targets: Set<Int>)
    private fun answers(f: Fixture) = Gll.gllWithRelations(f.start, f.input, setOf(0), f.targets)
        .parse().mapValues { it.value.pairs().toSet() }
    private fun body(name: String) = Nonterminal(name).also { n ->
        n.startState = RsmState(n, isStart = true, isFinal = true)
    }
    private fun deadReturns(from: RsmState, child: Nonterminal, finish: RsmState) {
        repeat(128) { i ->
            val slot = RsmState(from.nonterminal)
            slot.addEdge(Term("absent$i"), finish)
            from.addEdge(child, slot)
        }
    }

    // Break caught: an indexed pop drops final, mixed NT+terminal or multi-terminal continuations.
    @Test fun indexedPopKeepsAllNonEligibleContinuationShapes() {
        val root = Nonterminal("mixed-return-shapes")
        val start = RsmState(root, isStart = true).also { root.startState = it }
        val finish = RsmState(root, isFinal = true)
        val child = body("mixed-nullable")
        val accepting = RsmState(root, isFinal = true).also { it.addEdge(Term("a"), finish) }
        val mixed = RsmState(root)
        val other = Nonterminal("mixed-body")
        other.startState = RsmState(other, isStart = true).also {
            it.addEdge(Term("n"), RsmState(other, isFinal = true))
        }
        mixed.addEdge(other, finish)
        mixed.addEdge(Term("d"), finish)
        val multi = RsmState(root).also {
            it.addEdge(Term("b"), finish); it.addEdge(Term("c"), finish)
        }
        start.addEdge(child, accepting); start.addEdge(child, mixed); start.addEdge(child, multi)
        deadReturns(start, child, finish)
        val input = CursorInput((0..5).toSet(), listOf(
            Arc(0, "a", 1, relation(0 to 0)), Arc(0, "b", 2, relation(1 to 1)),
            Arc(0, "c", 3, relation(0 to 1)), Arc(0, "n", 4, relation(1 to 1)),
            Arc(0, "d", 5, relation(0 to 0))))
        assertEquals(mapOf((0 to 0) to setOf(0 to 0, 1 to 1),
            (0 to 1) to setOf(0 to 0), (0 to 2) to setOf(1 to 1),
            (0 to 3) to setOf(0 to 1), (0 to 4) to setOf(1 to 1),
            (0 to 5) to setOf(0 to 0)), answers(Fixture(start, input, (0..5).toSet())))
    }

    /** First return is necessary before back can produce the later prefix: no scheduling assumption. */
    private fun feedback(seedBothInitially: Boolean, exposeIndex: Boolean = true,
                         preferIndex: Boolean = true): Fixture {
        val root = Nonterminal("feedback-$seedBothInitially-$exposeIndex-$preferIndex")
        val start = RsmState(root, isStart = true).also { root.startState = it }
        val call = RsmState(root)
        val accepted = RsmState(root, isFinal = true)
        val child = body("feedback-child-$seedBothInitially")
        val resume = RsmState(root).also { it.addEdge(Term("a"), accepted) }
        start.addEdge(Term("gate0"), call)
        call.addEdge(child, resume)
        accepted.addEdge(Term("back"), call)
        // In the first case child P already contains both tags before the prefix grows.
        // In the second case back must seed a new tag and pop it at the same original end.
        deadReturns(if (seedBothInitially) start else call, child, accepted)
        val raw = CursorInput(setOf(0, 1), listOf(
            Arc(0, "gate0", 0, relation(0 to 0)), Arc(0, "a", 1, identity()),
            Arc(1, "back", 0, relation(0 to 1))), preferIndex)
        val input: FiniteDomainInput<Int> = if (exposeIndex) raw else object : FiniteDomainInput<Int> {
            override fun domain(vertex: Int) = raw.domain(vertex)
            override fun forEachMatching(vertex: Int, terminal: ITerminal,
                                         visit: (Int, FiniteRelation) -> Unit) = raw.forEachMatching(vertex, terminal, visit)
        }
        return Fixture(start, input, setOf(1))
    }

    // Break caught: existing caller/terminal registration suppresses a new prefix's old-pop replay.
    @Test fun laterPrefixForExistingCallerUsesHistoricalChildTag() {
        assertEquals(mapOf((0 to 1) to setOf(0 to 0, 0 to 1)), answers(feedback(true)))
    }

    // Break caught: the same end's new relation or an existing child's new seed tag is suppressed.
    @Test fun newTagAtSameChildEndReachesExistingCaller() {
        assertEquals(mapOf((0 to 1) to setOf(0 to 0, 0 to 1)), answers(feedback(false)))
    }

    // Break caught: a new caller after index construction misses its label chain or a new pop tag.
    @Test fun newCallerAfterFirstPopJoinsExistingAndNewLabelChains() {
        for (lateLabel in listOf("a", "b")) {
            val root = Nonterminal("late-caller-$lateLabel")
            val start = RsmState(root, isStart = true).also { root.startState = it }
            val firstCall = RsmState(root)
            val lateCall = RsmState(root)
            val bridge = RsmState(root)
            val finish = RsmState(root, isFinal = true)
            val child = body("late-child-$lateLabel")
            val firstReturn = RsmState(root).also { it.addEdge(Term("a"), bridge) }
            val lateReturn = RsmState(root).also { it.addEdge(Term(lateLabel), finish) }
            start.addEdge(Term("gate0"), firstCall)
            firstCall.addEdge(child, firstReturn)
            deadReturns(firstCall, child, finish)
            bridge.addEdge(Term("back"), lateCall)
            lateCall.addEdge(child, lateReturn)
            val input = CursorInput(setOf(0, 1, 2), listOf(
                Arc(0, "gate0", 0, relation(0 to 0)), Arc(0, "a", 1, identity()),
                Arc(1, "back", 0, relation(0 to 1)), Arc(0, "b", 2, identity())))
            val end = if (lateLabel == "a") 1 else 2
            assertEquals(mapOf((0 to end) to setOf(0 to 1)),
                answers(Fixture(start, input, setOf(1, 2))))
        }
    }

    // Break caught: capability absence or explicit provider opt-out accidentally loses returns.
    @Test fun plainAndDecliningInputsRetainTheirCompleteFallback() {
        for (seedBoth in listOf(false, true)) {
            assertEquals(mapOf((0 to 1) to setOf(0 to 0, 0 to 1)),
                answers(feedback(seedBoth, exposeIndex = false)))
            assertEquals(mapOf((0 to 1) to setOf(0 to 0, 0 to 1)),
                answers(feedback(seedBoth, preferIndex = false)))
        }
    }

    // Break caught: pop's candidate enumeration nests exact lookup, or fused shift nests lookahead.
    @Test fun returnCandidatesAndExactTransfersShareOneNonReentrantCursor() {
        val root = Nonterminal("return-index-cursor")
        val start = RsmState(root, isStart = true).also { root.startState = it }
        val finish = RsmState(root, isFinal = true)
        val after = RsmState(root).also { it.addEdge(Term("b"), finish) }
        val resume = RsmState(root).also { it.addEdge(Term("a"), after) }
        val child = body("cursor-child")
        start.addEdge(child, resume); deadReturns(start, child, finish)
        val input = CursorInput((0..4).toSet(), listOf(
            Arc(0, "a", 1, relation(0 to 0)), Arc(0, "a", 3, relation(1 to 1)),
            Arc(1, "b", 2, relation(0 to 0)), Arc(3, "b", 4, relation(1 to 1))))
        assertEquals(mapOf((0 to 2) to setOf(0 to 0), (0 to 4) to setOf(1 to 1)),
            answers(Fixture(start, input, setOf(2, 4))))
    }

    // Break caught: filtering/empty composition hides a malformed endpoint on a covered EMPTY callback.
    @Test fun indexedReturnStillValidatesAnEmptyTransferEndpoint() {
        val root = Nonterminal("return-index-empty-endpoint")
        val start = RsmState(root, isStart = true).also { root.startState = it }
        val finish = RsmState(root, isFinal = true)
        val resume = RsmState(root).also { it.addEdge(Term("a"), finish) }
        val child = body("empty-endpoint-child")
        start.addEdge(child, resume); deadReturns(start, child, finish)
        val input = CursorInput(setOf(0, 1), listOf(Arc(0, "a", 99, FiniteRelation.EMPTY)))
        assertFailsWith<IllegalArgumentException> { answers(Fixture(start, input, setOf(1))) }
    }

    // Break caught: same-label or value-equal physical returns/destinations overwrite one another.
    @Test fun sameLabelValueEqualPhysicalContinuationsBothSurvive() {
        val root = Nonterminal("return-index-physical")
        val start = RsmState(root, isStart = true).also { root.startState = it }
        val finish = RsmState(root, isFinal = true)
        val one = RsmState(root, numId = 701).also { it.addEdge(Term("fa"), finish) }
        val two = RsmState(root, numId = 701).also { it.addEdge(Term("fb"), finish) }
        val r1 = RsmState(root, numId = 700).also { it.addEdge(Term("a"), one) }
        val r2 = RsmState(root, numId = 700).also { it.addEdge(Term("a"), two) }
        assertEquals(one, two); assertTrue(one !== two)
        assertEquals(r1, r2); assertTrue(r1 !== r2)
        val child = body("physical-child")
        start.addEdge(child, r1); start.addEdge(child, r2); deadReturns(start, child, finish)
        val input = CursorInput((0..3).toSet(), listOf(Arc(0, "a", 1, identity()),
            Arc(1, "fa", 2, relation(0 to 0)), Arc(1, "fb", 3, relation(1 to 1))))
        assertEquals(mapOf((0 to 2) to setOf(0 to 0), (0 to 3) to setOf(1 to 1)),
            answers(Fixture(start, input, setOf(2, 3))))
    }
}
