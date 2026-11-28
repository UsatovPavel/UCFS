package parser.recognition

import org.junit.jupiter.api.Test
import org.ucfs.gss.GssNode
import org.ucfs.parser.recognition.RecognitionCompletions
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import kotlin.test.*

/** Prepared outside test sources until the old-core integration cost RED completes. */
class RecognitionCompletionsStorageTest {
    private data class Value(val id: Int) { override fun hashCode() = 1 }
    private fun <V> node(vertex: V): GssNode<V> {
        val nt = Nonterminal("A"); nt.startState = RsmState(nt, isStart = true)
        return GssNode(nt.startState, vertex)
    }

    @Test fun collisionGrowthNullAndEqualAliasesKeepAnExactEndpointSet() {
        val store = RecognitionCompletions<Value?>(); val callee = node<Value?>(Value(-1))
        assertTrue(store.record(callee, null))
        assertFalse(store.record(callee, null))
        repeat(64) {
            assertTrue(store.record(callee, Value(it)))
            assertFalse(store.record(callee, Value(it)), "equal aliases must not create duplicate completions")
        }
        val actual = mutableSetOf<Value?>()
        store.forEach(callee) { assertTrue(actual.add(it), "old-pop replay contains duplicate values") }
        assertEquals((0..63).mapTo(mutableSetOf<Value?>()) { Value(it) } + null, actual)
        assertEquals(65L, store.endpointCount)
    }

    @Test fun completionHistoriesAreOwnedByTheirPhysicalGssNode() {
        val nt = Nonterminal("A"); nt.startState = RsmState(nt, isStart = true)
        val first = GssNode(nt.startState, "input")
        val second = GssNode(nt.startState, "input")
        assertEquals(first, second); assertNotSame(first, second)
        val store = RecognitionCompletions<String>()
        assertTrue(store.record(first, "left")); assertTrue(store.record(second, "right"))
        val left = mutableSetOf<String>(); val right = mutableSetOf<String>()
        store.forEach(first, left::add); store.forEach(second, right::add)
        assertEquals(setOf("left"), left); assertEquals(setOf("right"), right)
        assertEquals(2L, store.endpointCount)
    }

    @Test fun aMissingHistoryHasNoCompletionsAndDoesNotPublishOne() {
        val store = RecognitionCompletions<String>(); val callee = node("start")
        store.forEach(callee) { fail("a fresh callee has no old completions") }
        assertEquals(0L, store.endpointCount)
        assertTrue(store.record(callee, "end"))
        val actual = mutableListOf<String>(); store.forEach(callee, actual::add)
        assertEquals(listOf("end"), actual)
    }

    @Test fun aReplayConsumerFailureIsPropagatedWithoutLosingStoredHistory() {
        val store = RecognitionCompletions<Int>(); val callee = node(0)
        store.record(callee, 1); store.record(callee, 2)
        val expected = IllegalStateException("consumer failed")
        val actual = assertFailsWith<IllegalStateException> { store.forEach(callee) { throw expected } }
        assertSame(expected, actual)
        assertTrue(store.record(callee, 3))
        val ends = mutableSetOf<Int>(); store.forEach(callee, ends::add)
        assertEquals(setOf(1, 2, 3), ends)
        assertEquals(3L, store.endpointCount)
    }
}
