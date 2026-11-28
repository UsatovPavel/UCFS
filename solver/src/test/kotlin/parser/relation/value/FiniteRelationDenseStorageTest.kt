package parser.relation.value

import org.junit.jupiter.api.Test
import org.ucfs.input.relation.FiniteRelation
import java.util.BitSet
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Prepared, not compiled or executed. Exercises mixed rows, not a solver benchmark. */
class FiniteRelationDenseStorageTest {
    // Break caught: clearing each row's own diagonal bit before interning makes
    // an otherwise identical full row unique and retains quadratic word payload.
    @Test fun aFullSquareSharesMixedRowsWithoutLosingItsDiagonal() {
        val size = 128
        val row = BitSet().apply { set(0, size) }
        val builder = FiniteRelation.Builder()
        repeat(size) { builder.addRow(it, row) }
        val relation = builder.build()
        row.clear()
        assertEquals(size * size, relation.pairs().count())
        assertEquals(size, relation.pairs().count { (from, to) -> from == to })
        assertTrue(relation.payloadWords in 1L..4L,
            "equal mixed rows retained ${relation.payloadWords} backing words")
    }

    // Break caught: operations that separately handle diagonal and mixed rows
    // can duplicate diagonal pairs or lose them when an operation changes ownership.
    @Test fun subtractingAndRestoringTheDiagonalKeepsExactPairs() {
        val domain = BitSet().apply { set(0, 3) }
        val square = FiniteRelation.Builder().apply {
            repeat(3) { addRow(it, domain) }
        }.build()
        val diagonal = FiniteRelation.identity(domain)
        val off = square.minus(diagonal)
        assertEquals(setOf(0 to 1, 0 to 2, 1 to 0, 1 to 2, 2 to 0, 2 to 1), off.pairs().toSet())
        assertEquals(emptySet(), off.intersect(diagonal).pairs().toSet())
        val restored = off.union(diagonal)
        assertEquals(setOf(0 to 0, 0 to 1, 0 to 2, 1 to 0, 1 to 1, 1 to 2,
            2 to 0, 2 to 1, 2 to 2), restored.pairs().toSet())
        assertEquals(9, restored.pairs().count(), "diagonal was enumerated twice")
        assertEquals(setOf(0 to 0, 1 to 1, 2 to 2), restored.intersect(diagonal).pairs().toSet())
        assertEquals(setOf(0 to 0, 1 to 1, 2 to 2), diagonal.intersect(restored).pairs().toSet())
        assertEquals(restored.pairs().toSet(), diagonal.compose(restored).pairs().toSet())
        assertEquals(restored.pairs().toSet(), restored.compose(diagonal).pairs().toSet())
    }
}
