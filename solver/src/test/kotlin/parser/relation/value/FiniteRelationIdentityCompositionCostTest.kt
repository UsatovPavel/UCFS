package parser.relation.value

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import java.util.BitSet
import org.junit.jupiter.api.Test
import org.ucfs.input.relation.FiniteRelation
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.random.Random

/** Literal relation laws and temporary-allocation resource controls. */
class FiniteRelationIdentityCompositionCostTest {
    companion object { @Volatile private var sink: FiniteRelation? = null }
    private fun bits(vararg tags: Int) = BitSet().apply { tags.forEach(::set) }
    private fun relation(vararg pairs: Pair<Int, Int>) = FiniteRelation.Builder().apply {
        pairs.forEach { (a, b) -> addRow(a, bits(b)) }
    }.build()
    private fun identity(vararg tags: Int) = FiniteRelation.identity(bits(*tags))

    // Break caught: assuming every equal relation is idempotent, or confusing domain and range.
    @Test fun identityShortcutsMustPreserveRestrictedAndOffDiagonalCorrelations() {
        val r = relation(0 to 2, 0 to 3, 1 to 2)
        val want = setOf(0 to 2, 0 to 3, 1 to 2)
        assertEquals(want, identity(0, 1).compose(r).pairs().toSet())
        assertEquals(want, r.compose(identity(2, 3)).pairs().toSet())
        assertEquals(setOf(0 to 2, 0 to 3), identity(0).compose(r).pairs().toSet())
        assertEquals(setOf(0 to 2, 1 to 2), r.compose(identity(2)).pairs().toSet())
        assertEquals(emptySet(), identity(2, 3).compose(r).pairs().toSet())
        assertEquals(emptySet(), r.compose(identity(0, 1)).pairs().toSet())
        assertEquals(setOf(1 to 1, 128 to 128),
            identity(0, 1, 128).compose(identity(1, 2, 128)).pairs().toSet())
        val nonIdempotent = relation(0 to 1, 1 to 2)
        assertEquals(setOf(0 to 2), nonIdempotent.compose(nonIdempotent).pairs().toSet())
    }

    // Break caught: constructing a fresh builder/maps/bitmaps for an unchanged immutable result.
    @Test fun unchangedIdentityCompositionsHaveBoundedTemporaryAllocation() {
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        assertTrue(bean.isThreadAllocatedMemorySupported)
        if (!bean.isThreadAllocatedMemoryEnabled) bean.isThreadAllocatedMemoryEnabled = true
        val thread = Thread.currentThread().id
        val diagonal = identity(0, 1, 63, 64, 127, 128, 512)
        val r = relation(0 to 2, 0 to 3, 1 to 2)
        val left = identity(0, 1)
        val right = identity(2, 3)
        val actions = listOf<Pair<String, () -> FiniteRelation>>(
            "equal-diagonal" to { diagonal.compose(diagonal) },
            "left-covering-identity" to { left.compose(r) },
            "right-covering-identity" to { r.compose(right) })
        val costs = actions.map { (name, operation) ->
            repeat(20000) { sink = operation() }
            val before = bean.getThreadAllocatedBytes(thread)
            repeat(10000) { sink = operation() }
            val bytes = bean.getThreadAllocatedBytes(thread) - before
            name to bytes / 10000.0
        }
        println("identity-compose allocated-bytes/op=$costs")
        // Resource budget, not one object identity or one exact JVM object layout.
        assertTrue(costs.all { it.second <= 128.0 },
            "unchanged immutable compositions should avoid rebuilding complete relation objects: $costs")
    }

    // Break caught: skipping a clear bit or treating a row's range as its source domain.
    @Test fun sparseWordBoundaryCompositionsMatchAnIndependentTupleJoin() {
        val random = Random(20261126)
        val tags = listOf(0, 1, 63, 64, 65, 127, 128, 129, 511, 512, 1023)
        repeat(200) { case ->
            val leftIdentity = tags.filter { random.nextBoolean() }.map { it to it }.toSet()
            val rightIdentity = tags.filter { random.nextBoolean() }.map { it to it }.toSet()
            val mixed = List(8) { tags[random.nextInt(tags.size)] to tags[random.nextInt(tags.size)] }.toSet()
            for ((left, right) in listOf(leftIdentity to mixed, mixed to rightIdentity,
                leftIdentity to rightIdentity)) {
                val expected = left.flatMap { (from, middle) -> right.mapNotNull { (source, to) ->
                    if (middle == source) from to to else null
                } }.toSet()
                val actual = relation(*left.toTypedArray()).compose(relation(*right.toTypedArray()))
                assertEquals(expected, actual.pairs().toSet(), "word-boundary case $case")
            }
        }
    }
}
