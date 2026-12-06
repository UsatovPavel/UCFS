package parser.relation.continuation

import org.junit.jupiter.api.Test
import org.ucfs.parser.relation.RelationalContinuationCache
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Cache answers, compute suppression, exact collisions and disabled fallback. */
class RelationalContinuationCacheTest {
    @Test fun repeatedViableKeyDoesNotRepeatTheInputLookup() {
        // Break caught: a cache which recomputes every hit preserves answers but misses its
        // resource contract; repeated continuation lookup must be avoided on the same key.
        val cache = RelationalContinuationCache(capacity = 1)
        var computations = 0
        repeat(5) {
            assertTrue(cache.allows(17, 23) { computations++; true })
        }
        assertEquals(1, computations)
    }

    @Test fun impossibleZeroKeyIsCachedWithoutUsingFalseAsTheEmptySentinel() {
        // Break caught: treating false or packed key zero as an empty cell repeats dead lookups.
        val cache = RelationalContinuationCache(capacity = 1)
        var computations = 0
        repeat(5) {
            assertFalse(cache.allows(0, 0) { computations++; false })
        }
        assertEquals(1, computations)
    }

    @Test fun forcedCollisionsNeverReuseTheOtherPhysicalStateOrPositionAnswer() {
        // Capacity one forces eviction on every distinct key. (1,0)/(0,1) also catch a
        // lossy OR/sum encoding; both Int.MAX_VALUE components must keep all their bits.
        val cache = RelationalContinuationCache(capacity = 1)
        assertFalse(cache.allows(0, 0) { false })
        assertTrue(cache.allows(1, 0) { true })
        assertFalse(cache.allows(0, 1) { false })
        assertTrue(cache.allows(Int.MAX_VALUE, Int.MAX_VALUE) { true })
        assertFalse(cache.allows(0, 0) { false })
    }

    @Test fun zeroCapacityRecomputesWithoutChangingPredicateAnswers() {
        // Break caught: disabled-cache mode dropping queries, returning a default, or indexing
        // an empty array. The predicate remains authoritative even when nothing is retained.
        val cache = RelationalContinuationCache(capacity = 0)
        var computations = 0
        repeat(2) { assertFalse(cache.allows(0, 0) { computations++; false }) }
        assertEquals(2, computations)
        assertTrue(cache.allows(0, 1) { true })
    }
}
