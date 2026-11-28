package parser.relation.value

import org.junit.jupiter.api.Test
import org.ucfs.input.relation.FiniteRelation
import java.util.BitSet
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Prepared storage acceptance, not executed. payloadWords counts distinct owned BitSet words only. */
class FiniteRelationStorageTest {
    @Test fun identityUsesWordsRatherThanOneStoredRowPerTag() {
        val size = 5000
        val relation = FiniteRelation.identity(BitSet().apply { set(0, size) })
        assertEquals(size, relation.pairs().count())
        assertTrue(relation.payloadWords <= (size + 63L) / 64L)
    }

    @Test fun equalColumnStarRowsShareTheirOwnedBitsetSnapshot() {
        val size = 5000
        val target = BitSet().apply { set(size - 1) }
        val builder = FiniteRelation.Builder()
        for (source in 0 until size) builder.addRow(source, target)
        val relation = builder.build()
        target.clear(); builder.addRow(0, BitSet().apply { set(0) })
        assertEquals(size, relation.pairs().count())
        assertTrue(relation.pairs().all { (_, to) -> to == size - 1 })
        // One common off-diagonal target row and one diagonal, excluding map/header overhead.
        assertTrue(relation.payloadWords <= 2L * ((size + 63L) / 64L),
            "identical column rows were copied: ${relation.payloadWords} retained words")
        assertEquals(size + 1, builder.build().pairs().count())
    }
}
