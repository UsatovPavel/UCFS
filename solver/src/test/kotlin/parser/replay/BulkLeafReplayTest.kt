package parser.replay

import java.io.IOException
import org.junit.jupiter.api.Test
import org.ucfs.gss.GssNode
import org.ucfs.parser.recognition.BulkLeafReplayState
import org.ucfs.parser.recognition.RecognitionCompletions
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import kotlin.test.*

/** Exact historical replay, conservative fallback, and query-local cache lifetime. */
class BulkLeafReplayTest {
    private fun nt(name: String) = Nonterminal(name).also { it.startState = RsmState(it, isStart = true) }

    private class F(
        values: List<Int> = listOf(0, 1, 2, 3, 5, 63, 64, 129),
        maxBytes: Long = 1L shl 20,
        maxSnapshot: Int = 65536,
        maxExceptions: Int = 65536,
        ordinals: Map<Int, Int>? = null,
    ) {
        val a = Nonterminal("bulk-caller").also { it.startState = RsmState(it, isStart = true) }
        val b = Nonterminal("bulk-child").also { it.startState = RsmState(it, isStart = true) }
        val caller = GssNode(a.startState, 0)
        val child = GssNode(b.startState, 0)
        val control = RsmState(a, isFinal = true)
        val other = RsmState(a, isFinal = true)
        val state = assertNotNull(BulkLeafReplayState.create(
            ordinals ?: values.withIndex().associate { it.value to it.index }, maxBytes, maxSnapshot))
        val c = RecognitionCompletions<Int>(maxRowExceptions = maxExceptions, enableColumns = false)
        init { c.enableBulkLeafReplay(state) }
        // These are events passed to ordinary resume, not final analysis pairs.
        fun replay(owner: GssNode<Int> = caller, at: RsmState = control): Pair<Boolean, List<Int>> {
            val output = ArrayList<Int>()
            val optimized = c.replayUnknownLeafEnds(child, owner, at) { output.add(it) }
            if (!optimized) c.forEach(child) { output.add(it) }
            return optimized to output
        }
    }

    @Test fun exactSelectedLeafDeliversDifferenceAndAcceptanceExceptions() {
        val f = F()
        f.c.record(f.caller, 1)
        f.c.recordAccepted(f.caller, 0, f.control); f.c.recordAccepted(f.caller, 64, f.control)
        listOf(0, 1, 63, 64, 129).forEach { f.c.record(f.child, it) }
        val (optimized, ends) = f.replay()
        assertTrue(optimized); assertEquals(setOf(1, 63, 129), ends.toSet()); assertEquals(3, ends.size)
        // E===A only removes E minus A; exceptions still need ordinary resume.
        val self = ArrayList<Int>()
        assertTrue(f.c.replayUnknownLeafEnds(f.caller, f.caller, f.control) { self.add(it) })
        assertEquals(listOf(1), self)
    }

    @Test fun lateSelectedAcceptanceChangesTheDeltaWithoutANewEndpoint() {
        val f = F(); f.c.record(f.caller, 1)
        f.c.recordAccepted(f.caller, 0, f.control); f.c.record(f.child, 1)
        assertEquals(true to listOf(1), f.replay())
        val before = f.c.endpointCount
        assertFalse(f.c.recordAccepted(f.caller, 1, f.control))
        assertEquals(before, f.c.endpointCount)
        val (optimized, ends) = f.replay(); assertTrue(optimized); assertTrue(ends.isEmpty())
    }

    @Test fun completionAtAnotherFinalDoesNotProveTheRequestedControl() {
        val f = F(); f.c.recordAccepted(f.caller, 1, f.other); f.c.record(f.child, 1)
        assertEquals(false to listOf(1), f.replay())
    }

    @Test fun disabledProofCannotTurnClearedExceptionsIntoAcceptance() {
        val f = F(maxExceptions = 0)
        f.c.recordAccepted(f.caller, 0, f.control); f.c.record(f.child, 1)
        assertEquals(true to listOf(1), f.replay())
        f.c.record(f.caller, 1)
        assertEquals(false to listOf(1), f.replay())
    }

    private class Value(val id: Int) {
        var onHash: (() -> Unit)? = null
        override fun hashCode(): Int { onHash?.invoke(); return 17 }
        override fun equals(other: Any?) = other is Value && id == other.id
    }

    @Test fun nullAndCollidingAliasesUseTheCalleeHistoryRepresentative() {
        val a = nt("null-caller"); val b = nt("null-child")
        val caller = GssNode<Value?>(a.startState, null); val child = GssNode<Value?>(b.startState, null)
        val control = RsmState(a, isFinal = true)
        val dictionary = Value(1); val stored = Value(1); val unrelated = Value(9)
        val state = assertNotNull(BulkLeafReplayState.create(mapOf<Value?, Int>(null to 0, dictionary to 1, unrelated to 2)))
        val c = RecognitionCompletions<Value?>(enableColumns = false); c.enableBulkLeafReplay(state)
        c.recordAccepted(caller, unrelated, control); c.record(child, null); c.record(child, stored)
        val output = ArrayList<Value?>()
        assertTrue(c.replayUnknownLeafEnds(child, caller, control) { output.add(it) })
        assertEquals(2, output.size); assertTrue(output.contains(null))
        assertSame(stored, output.single { it?.id == 1 }); assertNotSame(dictionary, stored)
    }

    @Test fun equalPhysicalGssNodesKeepSeparateCompletionAuthorities() {
        val f = F(); val equal = GssNode(f.caller.rsm, f.caller.inputPosition)
        assertEquals(f.caller, equal); assertNotSame(f.caller, equal)
        f.c.recordAccepted(f.caller, 0, f.control); f.c.recordAccepted(equal, 1, f.control)
        f.c.record(f.child, 0); f.c.record(f.child, 1)
        assertEquals(true to listOf(1), f.replay())
        assertEquals(true to listOf(0), f.replay(equal))
        val alias = ArrayList<Int>()
        assertTrue(f.c.replayUnknownLeafEnds(f.caller, equal, f.control) { alias.add(it) })
        assertEquals(listOf(0), alias)
    }

    @Test fun unknownOrdinalsFallBackWithoutDroppingTheirEndpoints() {
        val f = F(values = listOf(0, 1)); f.c.recordAccepted(f.caller, 0, f.control); f.c.record(f.child, 99)
        assertEquals(false to listOf(99), f.replay())
    }

    @Test fun exhaustedIndexBudgetUsesTheCompleteOrdinaryReplay() {
        val f = F(values = listOf(0, 1), maxBytes = 512)
        f.c.recordAccepted(f.caller, 0, f.control); f.c.record(f.child, 0); f.c.record(f.child, 1)
        val (optimized, ends) = f.replay()
        assertFalse(optimized); assertEquals(setOf(0, 1), ends.toSet()); assertEquals(2, ends.size)
        assertTrue(f.state.retainedBytes <= 512); assertTrue(f.state.peakBytes <= 512)
        // With enough room for two hot rows, pressure from a third must not
        // permanently prevent their later reuse; eviction may first fall back.
        val warm = F(values = listOf(0, 1, 2, 3), maxBytes = 1024)
        warm.c.recordAccepted(warm.caller, 0, warm.control); warm.c.record(warm.child, 1)
        assertEquals(true to listOf(1), warm.replay())
        val nextChild = GssNode(warm.b.startState, 2); warm.c.record(nextChild, 2)
        repeat(2) { attempt ->
            val out = ArrayList<Int>()
            val fast = warm.c.replayUnknownLeafEnds(nextChild, warm.caller, warm.control) { out.add(it) }
            if (!fast) warm.c.forEach(nextChild) { out.add(it) }
            assertEquals(setOf(2), out.toSet())
            if (attempt == 1) assertTrue(fast, "feasible hot pair stayed disabled after cache pressure")
        }
        assertTrue(warm.state.retainedBytes <= 1024); assertTrue(warm.state.peakBytes <= 1024)
    }

    @Test fun oversizedDeltaFallsBackBeforeAnyOptimizedPrefixIsSent() {
        val f = F(maxSnapshot = 2); f.c.recordAccepted(f.caller, 0, f.control)
        listOf(0, 1, 3, 5).forEach { f.c.record(f.child, it) }
        val (optimized, ends) = f.replay()
        assertFalse(optimized); assertEquals(setOf(0, 1, 3, 5), ends.toSet()); assertEquals(4, ends.size)
    }

    @Test fun mutationDuringLazyIndexBuildCannotPublishAnIncompleteRow() {
        lateinit var f: F
        val backing = mapOf(0 to 0, 1 to 1, 2 to 2)
        var changed = false
        val map = object : Map<Int, Int> by backing {
            override fun get(key: Int): Int? {
                if (key == 1 && !changed) { changed = true; f.c.record(f.child, 2) }
                return backing[key]
            }
        }
        f = F(ordinals = map); f.c.recordAccepted(f.caller, 0, f.control); f.c.record(f.child, 1)
        val (optimized, ends) = f.replay()
        assertTrue(changed); assertFalse(optimized); assertEquals(setOf(1, 2), ends.toSet())
        val again = f.replay(); assertEquals(setOf(1, 2), again.second.toSet())
    }

    @Test fun representativeLookupMutationInvalidatesThePreparedProof() {
        val a = nt("lookup-caller"); val b = nt("lookup-child")
        val zero = Value(0); val dictionary = Value(1); val stored = Value(1)
        val caller = GssNode(a.startState, zero); val child = GssNode(b.startState, zero)
        val control = RsmState(a, isFinal = true)
        val c = RecognitionCompletions<Value>(enableColumns = false)
        val state = assertNotNull(BulkLeafReplayState.create(mapOf(zero to 0, dictionary to 1)))
        c.enableBulkLeafReplay(state); c.recordAccepted(caller, zero, control); c.record(child, stored)
        assertTrue(c.replayUnknownLeafEnds(child, caller, control) { assertSame(stored, it) })
        var changed = false
        dictionary.onHash = {
            dictionary.onHash = null; changed = true
            assertFailsWith<IllegalStateException> { c.retireBulkIndices() }
            c.recordAccepted(caller, stored, control)
        }
        val output = ArrayList<Value>()
        val optimized = c.replayUnknownLeafEnds(child, caller, control) { output.add(it) }
        if (!optimized) c.forEach(child) { output.add(it) }
        assertTrue(changed); assertFalse(optimized); assertEquals(setOf(1), output.map { it.id }.toSet())
        output.forEach { assertSame(stored, it) }
    }

    @Test fun retiredAuthorityReleasesItsRowsBeforeTheNextEpoch() {
        val f = F(); val baseline = f.state.retainedBytes
        f.c.recordAccepted(f.caller, 0, f.control); f.c.record(f.child, 1)
        assertEquals(true to listOf(1), f.replay()); assertTrue(f.state.retainedBytes > baseline)
        f.c.retireBulkIndices()
        // Scratch may be retained query-wide, but no old index may reactivate.
        assertFalse(f.c.replayUnknownLeafEnds(f.child, f.caller, f.control) { fail("retired index replay") })
        val fresh = RecognitionCompletions<Int>(enableColumns = false); fresh.enableBulkLeafReplay(f.state)
        fresh.recordAccepted(f.caller, 0, f.control); fresh.record(f.child, 2)
        val output = ArrayList<Int>()
        assertTrue(fresh.replayUnknownLeafEnds(f.child, f.caller, f.control) { output.add(it) })
        assertEquals(listOf(2), output)
    }

    @Test fun checkedOptionalIndexFailuresReleasePartialWorkAndRetainNewEndsOnRetry() {
        val backing = mapOf(0 to 0, 1 to 1, 2 to 2)
        var fault: Int? = 1
        val failure = IOException("optional ordinal lookup fault")
        val map = object : Map<Int, Int> by backing {
            override fun get(key: Int): Int? { if (key == fault) throw failure; return backing[key] }
        }
        val f = F(ordinals = map); f.c.recordAccepted(f.caller, 0, f.control); f.c.record(f.child, 1)
        val initial = f.state.retainedBytes
        assertSame(failure, assertFailsWith<IOException> { f.replay() })
        repeat(16) {
            try { f.replay() } catch (again: IOException) { assertSame(failure, again) }
            // At most the complete one-word caller row/metadata (208 model B)
            // can remain; each failed child construction must release its work.
            assertTrue(f.state.retainedBytes <= initial + 208, "partial index reservation leaked")
        }
        fault = null; assertEquals(listOf(1), f.replay().second)
        val update = F(ordinals = map)
        update.c.recordAccepted(update.caller, 0, update.control); update.c.record(update.child, 1)
        assertEquals(true to listOf(1), update.replay())
        fault = 2
        assertSame(failure, assertFailsWith<IOException> { update.c.record(update.child, 2) })
        fault = null
        val ends = update.replay().second
        assertEquals(setOf(1, 2), ends.toSet())
    }

    @Test fun constructionCallbackCmeAbortsWithoutRetryAndClearsReplayGuard() {
        lateinit var f: F
        val backing = mapOf(0 to 0, 1 to 1, 2 to 2)
        val failure = java.util.ConcurrentModificationException("construction callback abort")
        var once = true
        val dictionary = object : Map<Int, Int> by backing {
            override fun get(key: Int): Int? {
                if (key == 1 && once) {
                    once = false; f.c.record(f.child, 2); throw failure
                }
                return backing[key]
            }
        }
        f = F(ordinals = dictionary)
        f.c.recordAccepted(f.caller, 0, f.control); f.c.record(f.child, 1)
        val output = ArrayList<Int>()
        assertSame(failure, assertFailsWith<java.util.ConcurrentModificationException> {
            val fast = f.c.replayUnknownLeafEnds(f.child, f.caller, f.control) { output.add(it) }
            if (!fast) f.c.forEach(f.child) { output.add(it) }
        })
        assertTrue(output.isEmpty(), "callback failure must abort before scalar retry")
        assertEquals(setOf(1, 2), f.replay().second.toSet(), "replay guard not released")
    }

    @Test fun representativeHashCmeAbortsWithoutRetryAndClearsReplayGuard() {
        val a = nt("abort-caller"); val b = nt("abort-child")
        val zero = Value(0); val dictionary = Value(1); val stored = Value(1); val second = Value(2)
        val caller = GssNode(a.startState, zero); val child = GssNode(b.startState, zero)
        val control = RsmState(a, isFinal = true)
        val c = RecognitionCompletions<Value>(enableColumns = false)
        c.enableBulkLeafReplay(assertNotNull(BulkLeafReplayState.create(mapOf(zero to 0, dictionary to 1, second to 2))))
        c.recordAccepted(caller, zero, control); c.record(child, stored)
        assertTrue(c.replayUnknownLeafEnds(child, caller, control) {})
        val failure = java.util.ConcurrentModificationException("representative hash abort")
        dictionary.onHash = { dictionary.onHash = null; c.record(child, second); throw failure }
        val output = ArrayList<Value>()
        assertSame(failure, assertFailsWith<java.util.ConcurrentModificationException> {
            val fast = c.replayUnknownLeafEnds(child, caller, control) { output.add(it) }
            if (!fast) c.forEach(child) { output.add(it) }
        })
        assertTrue(output.isEmpty())
        assertTrue(c.replayUnknownLeafEnds(child, caller, control) { output.add(it) })
        assertEquals(setOf(1, 2), output.map { it.id }.toSet())
        assertSame(stored, output.single { it.id == 1 })
    }

    @Test fun deliveryCallbackCmeAbortsWithoutRetryAndClearsReplayGuard() {
        val f = F(); f.c.recordAccepted(f.caller, 0, f.control); f.c.record(f.child, 1)
        val failure = java.util.ConcurrentModificationException("delivery abort")
        var calls = 0
        val visit: (Int) -> Unit = {
            calls++
            if (calls == 1) { f.c.record(f.child, 2); throw failure }
        }
        assertSame(failure, assertFailsWith<java.util.ConcurrentModificationException> {
            val fast = f.c.replayUnknownLeafEnds(f.child, f.caller, f.control, visit)
            if (!fast) f.c.forEach(f.child, visit)
        })
        assertEquals(1, calls, "failed visitor must not be retried")
        assertEquals(setOf(1, 2), f.replay().second.toSet())
    }

    private class CostKey(val id: Int) {
        override fun hashCode(): Int { lookups++; return id }
        override fun equals(other: Any?) = other is CostKey && id == other.id
        companion object { var lookups = 0L }
    }

    @Test fun singletonChildrenDoNotScanHugeExceptionsOrBuildHugeColdCallerRows() {
        val values = List(65537) { CostKey(it) }
        val dictionary = values.withIndex().associate { it.value to it.index }
        val a = nt("singleton-caller"); val b = nt("singleton-child")
        val control = RsmState(a, isFinal = true)
        val caller = GssNode(a.startState, values[0])
        val warmChild = GssNode(b.startState, values[0])
        fun completions() = RecognitionCompletions<CostKey>(enableColumns = false).also {
            it.enableBulkLeafReplay(assertNotNull(BulkLeafReplayState.create(dictionary, 16L shl 20)))
        }
        for (warmExceptions in listOf(true, false)) {
            val c = completions()
            c.recordAccepted(caller, values[0], control)
            if (warmExceptions) {
                c.record(warmChild, values[0])
                assertTrue(c.replayUnknownLeafEnds(warmChild, caller, control) { fail("known warm endpoint") })
                values.drop(1).forEach { c.record(caller, it) }
            } else values.drop(1).forEach { c.recordAccepted(caller, it, control) }
            CostKey.lookups = 0
            val output = ArrayList<CostKey>()
            repeat(8) { index ->
                val child = GssNode(b.startState, values[index + 1])
                c.record(child, values[0])
                val fast = c.replayUnknownLeafEnds(child, caller, control) { output.add(it) }
                if (!fast) c.forEach(child) { endpoint ->
                    if (!c.wasAcceptedAt(caller, control, endpoint)) output.add(endpoint)
                }
            }
            assertTrue(output.isEmpty(), "every singleton end was already accepted at the selected leaf")
            assertTrue(CostKey.lookups <= 512,
                "singleton replay scanned a large caller: warmExceptions=$warmExceptions hashes=${CostKey.lookups}")
        }
    }

}
