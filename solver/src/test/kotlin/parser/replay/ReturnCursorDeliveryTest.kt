package parser.replay

import java.util.ConcurrentModificationException
import java.io.IOException
import org.junit.jupiter.api.Test
import org.ucfs.gss.GssNode
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.Edge
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.recognition.DeferredReturnGroups
import org.ucfs.parser.recognition.RecognitionCompletions
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.*

/** Literal delivery controls; the whole-query heap witness separately pins the cost. */
class ReturnCursorDeliveryTest {
    private fun nt(name: String) = Nonterminal(name).also { it.startState = RsmState(it, isStart = true) }
    private fun slot(owner: Nonterminal, label: String, target: RsmState) =
        RsmState(owner).also { it.addEdge(Term(label), target) }

    private class Fixture(val input: InputGraph<Int, TerminalInputLabel> = InputGraph()) {
        val a = Nonterminal("cursor-caller").also { it.startState = RsmState(it, isStart = true) }
        val b = Nonterminal("cursor-child").also { it.startState = RsmState(it, isStart = true) }
        val child = GssNode(b.startState, 1)
        val caller = GssNode(a.startState, 0)
        val destination = RsmState(a, isFinal = true)
        val output = ArrayList<Int>()
        var onSend: ((Int) -> Unit)? = null
        val groups = DeferredReturnGroups(input) { _, _, end -> output.add(end); onSend?.invoke(end) }
        init {
            input.addEdge(1, TerminalInputLabel(Term("a")), 11)
            input.addEdge(2, TerminalInputLabel(Term("a")), 22)
            input.addEdge(1, TerminalInputLabel(Term("b")), 12)
            groups.enableEpochRetirement(useCursors = true)
        }
        fun add(label: String = "a", owner: GssNode<Int> = caller, target: RsmState = destination) {
            groups.add(child, owner, RsmState(a).also { it.addEdge(Term(label), target) })
        }
    }

    // Dropping replay-from-zero on a new terminal loses12 without a new pop.
    @Test fun lateTerminalRevisitsTheConsumedPrefix() {
        val f = Fixture(); f.add(); f.groups.popped(f.child, 1)
        assertTrue(f.groups.flushOne()); assertEquals(listOf(11), f.output)
        f.add("b"); assertTrue(f.groups.flushOne())
        assertEquals(setOf(11, 12), f.output.toSet())
        assertEquals(1, f.output.count { it == 12 })
        assertFalse(f.groups.flushOne())
    }

    // An index surviving retirement skips22 because the new log starts at0.
    @Test fun repeatedIndicesInLaterEpochsDoNotSkipNewEnds() {
        val f = Fixture(); f.add(); f.groups.popped(f.child, 1)
        assertTrue(f.groups.flushOne()); f.groups.retireCompletedEnds()
        f.groups.popped(f.child, 2); assertTrue(f.groups.flushOne())
        f.groups.popped(f.child, 1); assertTrue(f.groups.flushOne())
        assertEquals(listOf(11, 22, 11), f.output)
        f.groups.retireCompletedEnds(); f.add("b"); f.groups.popped(f.child, 1)
        assertTrue(f.groups.flushOne()); assertEquals(setOf(11, 12), f.output.takeLast(2).toSet())
        assertFalse(f.groups.flushOne())
    }

    // Acknowledging the current mutable log after send erases the requeued22.
    @Test fun popDuringSendRemainsAnUnconsumedObligation() {
        val f = Fixture(); var added = false
        f.onSend = { if (!added) { added = true; f.groups.popped(f.child, 2) } }
        f.add(); f.groups.popped(f.child, 1)
        assertTrue(f.groups.flushOne()); assertTrue(f.groups.flushOne())
        assertEquals(listOf(11, 22), f.output); assertFalse(f.groups.flushOne())
    }

    // Clearing allEnds after a send callback registersb would lose12.
    @Test fun terminalRegisteredDuringSendRemainsQueuedForOldEnds() {
        val f = Fixture(); var added = false
        f.onSend = { if (!added) { added = true; f.add("b") } }
        f.add(); f.groups.popped(f.child, 1)
        assertTrue(f.groups.flushOne()); assertTrue(f.groups.flushOne())
        assertEquals(setOf(11, 12), f.output.toSet()); assertEquals(1, f.output.count { it == 12 })
        assertFalse(f.groups.flushOne())
    }

    // Losing a dequeued task on collection failure makes retry silently empty.
    @Test fun failedTargetCollectionDoesNotAcknowledgeOrDiscardThePrefix() {
        var fault = true
        val input = object : InputGraph<Int, TerminalInputLabel>() {
            override fun getEdges(from: Int): MutableList<Edge<Int, TerminalInputLabel>> {
                if (fault) throw IllegalStateException("edge lookup fault")
                return super.getEdges(from)
            }
        }
        val f = Fixture(input); f.add(); f.groups.popped(f.child, 1)
        assertFailsWith<IllegalStateException> { f.groups.flushOne() }; assertTrue(f.output.isEmpty())
        fault = false; assertTrue(f.groups.flushOne())
        assertEquals(listOf(11), f.output); assertFalse(f.groups.flushOne())
    }

    // Reading a growing log as a completed snapshot can acknowledge an unseen end.
    @Test fun mutationDuringCollectionFailsFastThenCanReplayTheCompletePrefix() {
        lateinit var f: Fixture
        var changed = false
        val input = object : InputGraph<Int, TerminalInputLabel>() {
            override fun getEdges(from: Int): MutableList<Edge<Int, TerminalInputLabel>> {
                if (!changed) { changed = true; f.groups.popped(f.child, 2) }
                return super.getEdges(from)
            }
        }
        f = Fixture(input); f.add(); f.groups.popped(f.child, 1)
        assertFailsWith<ConcurrentModificationException> { f.groups.flushOne() }
        assertTrue(f.output.isEmpty()); assertTrue(f.groups.flushOne())
        assertEquals(setOf(11, 22), f.output.toSet()); assertFalse(f.groups.flushOne())
    }

    // Empty queue does not imply no active flush: send is still using its snapshot.
    @Test fun retirementCannotRunInsideAnActiveFlush() {
        val f = Fixture(); var checked = false
        f.onSend = { assertFailsWith<IllegalStateException> { f.groups.retireCompletedEnds() }; checked = true }
        f.add(); f.groups.popped(f.child, 1); assertTrue(f.groups.flushOne()); assertTrue(checked)
        f.groups.retireCompletedEnds(); assertEquals(0L, f.groups.retainedEndCount)
    }

    // Recursive flush cannot consume the same group's unacknowledged snapshot.
    @Test fun nestedFlushIsRejectedBeforeAnotherTaskCanBeDequeued() {
        val f = Fixture(); var checked = false
        f.onSend = {
            if (!checked) {
                checked = true; f.groups.popped(f.child, 2)
                assertFailsWith<IllegalStateException> { f.groups.flushOne() }
            }
        }
        f.add(); f.groups.popped(f.child, 1)
        assertTrue(f.groups.flushOne()); assertTrue(f.groups.flushOne())
        assertEquals(listOf(11, 22), f.output); assertFalse(f.groups.flushOne())
    }

    // An exception from send cannot turn an uncompleted prefix into a success.
    @Test fun sendFailureLeavesTheSnapshotAvailableForRetry() {
        val f = Fixture(); var fault = true
        f.onSend = { if (fault) throw IllegalStateException("send fault") }
        f.add(); f.groups.popped(f.child, 1); f.groups.popped(f.child, 2)
        assertFailsWith<IllegalStateException> { f.groups.flushOne() }
        assertEquals(1, f.output.size)
        fault = false; assertTrue(f.groups.flushOne())
        assertEquals(setOf(11, 22), f.output.toSet()); assertFalse(f.groups.flushOne())
    }

    // Checked callback failures must preserve the same unacknowledged obligation.
    @Test fun checkedCollectionFailureRemainsPendingAndBlocksRetirementUntilRetry() {
        var fault = true
        val failure = IOException("recoverable edge lookup")
        val input = object : InputGraph<Int, TerminalInputLabel>() {
            override fun getEdges(from: Int): MutableList<Edge<Int, TerminalInputLabel>> {
                if (fault) throw failure
                return super.getEdges(from)
            }
        }
        val f = Fixture(input); f.add(); f.groups.popped(f.child, 1)
        assertSame(failure, assertFailsWith<IOException> { f.groups.flushOne() })
        assertFailsWith<IllegalStateException> { f.groups.retireCompletedEnds() }
        fault = false; assertTrue(f.groups.flushOne())
        assertEquals(listOf(11), f.output); assertFalse(f.groups.flushOne())
        f.groups.retireCompletedEnds(); assertEquals(0L, f.groups.retainedEndCount)
    }

    @Test fun checkedSendFailureDoesNotDiscardUnseenTargets() {
        val f = Fixture(); var fault = true
        val failure = IOException("recoverable send")
        f.onSend = { if (fault) throw failure }
        f.add(); f.groups.popped(f.child, 1); f.groups.popped(f.child, 2)
        assertSame(failure, assertFailsWith<IOException> { f.groups.flushOne() })
        assertFailsWith<IllegalStateException> { f.groups.retireCompletedEnds() }
        fault = false; assertTrue(f.groups.flushOne())
        assertEquals(setOf(11, 22), f.output.toSet()); assertFalse(f.groups.flushOne())
        f.groups.retireCompletedEnds()
    }

    // A shared cursor across distinct caller/return keys loses one continuation.
    @Test fun callersAndReturnDestinationsConsumeIndependentPrefixes() {
        val input = InputGraph<Int, TerminalInputLabel>().apply {
            addEdge(1, TerminalInputLabel(Term("a")), 11)
            addEdge(2, TerminalInputLabel(Term("a")), 22)
        }
        val a = nt("distinct-caller"); val b = nt("distinct-child")
        val child = GssNode(b.startState, 1); val first = GssNode(a.startState, 0)
        val second = GssNode(a.startState, 10)
        val d1 = RsmState(a, isFinal = true); val d2 = RsmState(a, isFinal = true)
        val output = ArrayList<Triple<Int, RsmState, Int>>()
        val groups = DeferredReturnGroups(input) { owner, destination, end -> output.add(Triple(owner.inputPosition, destination, end)) }
        groups.enableEpochRetirement(useCursors = true)
        groups.add(child, first, slot(a, "a", d1)); groups.add(child, second, slot(a, "a", d1))
        groups.add(child, first, slot(a, "a", d2)); groups.popped(child, 1)
        while (groups.flushOne()) { }
        groups.popped(child, 2); while (groups.flushOne()) { }
        assertEquals(setOf(Triple(0, d1, 11), Triple(10, d1, 11), Triple(0, d2, 11),
            Triple(0, d1, 22), Triple(10, d1, 22), Triple(0, d2, 22)), output.toSet())
        assertEquals(6, output.size)
    }

    // Equal callee aliases must share notification authority, not a fresh log each.
    @Test fun equalCalleeAliasesAndDuplicatePopsDoNotDuplicateTheSuffix() {
        val f = Fixture(); f.add(); f.groups.popped(f.child, 1); assertTrue(f.groups.flushOne())
        val alias = GssNode(f.b.startState, 1)
        f.groups.popped(alias, 2); f.groups.popped(f.child, 2)
        assertTrue(f.groups.flushOne()); assertEquals(listOf(11, 22), f.output)
        assertFalse(f.groups.flushOne())
    }

    private data class Collision(val id: Int) { override fun hashCode() = 0 }

    private class HashCallback(val id: Int) {
        var onHash: (() -> Unit)? = null
        override fun hashCode(): Int { onHash?.invoke(); return id }
        override fun equals(other: Any?) = other is HashCallback && id == other.id
    }

    // Empty queue can occur inside HashSet.add; retiring then changes the active receiver.
    @Test fun retirementCannotInterruptAnEndpointMembershipUpdate() {
        val one = HashCallback(1); val two = HashCallback(2)
        val input = InputGraph<HashCallback, TerminalInputLabel>().apply {
            addEdge(one, TerminalInputLabel(Term("a")), HashCallback(11))
            addEdge(two, TerminalInputLabel(Term("a")), HashCallback(22))
            addEdge(one, TerminalInputLabel(Term("b")), HashCallback(12))
        }
        val a = nt("hash-caller"); val b = nt("hash-child")
        val child = GssNode(b.startState, HashCallback(-1))
        val caller = GssNode(a.startState, HashCallback(-2))
        val destination = RsmState(a, isFinal = true); val output = ArrayList<Int>()
        val groups = DeferredReturnGroups(input) { _, _, end -> output.add(end.id) }
        groups.enableEpochRetirement(useCursors = true)
        groups.add(child, caller, slot(a, "a", destination))
        groups.popped(child, one); assertTrue(groups.flushOne())
        var attempted = false
        two.onHash = {
            two.onHash = null; attempted = true
            assertFailsWith<IllegalStateException> { groups.retireCompletedEnds() }
        }
        groups.popped(child, two); assertTrue(attempted)
        assertTrue(groups.flushOne()); assertEquals(listOf(11, 22), output)
        groups.popped(child, two); assertFalse(groups.flushOne())
        groups.add(child, caller, slot(a, "b", destination)); assertTrue(groups.flushOne())
        assertEquals(setOf(11, 22, 12), output.toSet())
    }

    // Rebuilding from dictionary representatives changes callbacks; null is a real endpoint.
    @Test fun nullCollisionsAndStoredRepresentativesSurviveCursorReplay() {
        val first = Collision(1); val second = Collision(2); val seen = ArrayList<Collision?>()
        val input = object : InputGraph<Collision?, TerminalInputLabel>() {
            override fun getEdges(from: Collision?): MutableList<Edge<Collision?, TerminalInputLabel>> {
                seen.add(from); return super.getEdges(from)
            }
        }
        input.addEdge(null, TerminalInputLabel(Term("a")), Collision(10))
        input.addEdge(first, TerminalInputLabel(Term("a")), Collision(11))
        input.addEdge(second, TerminalInputLabel(Term("a")), Collision(12))
        val a = nt("null-caller"); val b = nt("null-child")
        val child = GssNode<Collision?>(b.startState, null)
        val caller = GssNode<Collision?>(a.startState, null); val output = HashSet<Collision?>()
        val groups = DeferredReturnGroups(input) { _, _, end -> output.add(end) }
        groups.oldEnds = { _, visit -> visit(null); visit(first) }
        groups.enableEpochRetirement(useCursors = true)
        groups.add(child, caller, slot(a, "a", RsmState(a, isFinal = true)))
        groups.popped(child, Collision(1)); assertTrue(groups.flushOne())
        assertSame(first, seen.single { it?.id == 1 }); assertTrue(seen.contains(null))
        groups.popped(child, second); assertTrue(groups.flushOne()); groups.popped(child, null)
        assertFalse(groups.flushOne()); assertEquals(setOf<Collision?>(Collision(10), Collision(11), Collision(12)), output)
    }

    // Same numeric virtual site can still gain an ordinary target from a late spelling.
    @Test fun numericAliasTerminalStillReplaysAllKnownEnds() {
        val input = CallLoopInputGraph().apply {
            addCallLoops(1, false, BitSet().apply { set(7) })
            addEdge(1, TerminalInputLabel(Term("cp--07")), 2)
        }
        val a = nt("alias-caller"); val b = nt("alias-child")
        val child = GssNode(b.startState, 1); val caller = GssNode(a.startState, 0)
        val destination = RsmState(a, isFinal = true); val output = HashSet<Int>()
        val groups = DeferredReturnGroups(input) { _, _, end -> output.add(end) }
        groups.oldEnds = { _, visit -> visit(1) }; groups.enableEpochRetirement(useCursors = true)
        groups.add(child, caller, slot(a, "cp--7", destination)); assertTrue(groups.flushOne())
        assertEquals(setOf(1), output)
        groups.add(child, caller, slot(a, "cp--07", destination)); assertTrue(groups.flushOne())
        assertEquals(setOf(1, 2), output); assertFalse(groups.flushOne())
    }

    // The opt-in property alone cannot switch a borrowed non-epoch history's ownership.
    @Test fun nonEpochSharedHistoriesKeepTheirExistingDeliveryPath() {
        val property = "ucfs.gll.return-log-cursors"; val previous = System.getProperty(property)
        try {
            System.setProperty(property, "true")
            val input = InputGraph<Int, TerminalInputLabel>().apply {
                addEdge(1, TerminalInputLabel(Term("a")), 11)
                addEdge(2, TerminalInputLabel(Term("a")), 22)
            }
            val a = nt("shared-caller"); val b = nt("shared-child")
            val child = GssNode(b.startState, 1); val caller = GssNode(a.startState, 0)
            val cache = RecognitionCompletions<Int>(); val output = ArrayList<Int>()
            val groups = DeferredReturnGroups(input) { _, _, end -> output.add(end) }
            groups.shareHistories { cache }; cache.record(child, 1)
            groups.add(child, caller, slot(a, "a", RsmState(a, isFinal = true)))
            assertTrue(groups.flushOne()); cache.record(child, 2); groups.popped(child, 2)
            assertTrue(groups.flushOne()); assertEquals(listOf(11, 22), output)
        } finally { if (previous == null) System.clearProperty(property) else System.setProperty(property, previous) }
    }
}
