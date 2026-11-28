package parser.relation.value

import org.junit.jupiter.api.Test
import org.ucfs.input.relation.FiniteRelation
import java.util.BitSet
import kotlin.test.assertEquals

/** Future acceptance sources only; no implementation/compilation before phase 3. */
class FiniteRelationTest {
    private fun tags(vararg values: Int) = BitSet().apply { values.forEach(::set) }
    private fun relation(vararg pairs: Pair<Int, Int>): FiniteRelation {
        val builder = FiniteRelation.Builder()
        pairs.forEach { (from, to) -> builder.addRow(from, tags(to)) }
        return builder.build()
    }

    @Test fun compositionJoinsTheIntermediateTagWithoutCreatingACartesianProduct() {
        val left = relation(0 to 1, 0 to 2, 1 to 0)
        val right = relation(1 to 2, 2 to 0, 0 to 1)
        assertEquals(setOf(0 to 2, 0 to 0, 1 to 1), left.compose(right).pairs().toSet())
    }

    @Test fun deltaExcludesOnlyAlreadyKnownPairs() {
        val old = relation(0 to 0, 1 to 2)
        val update = relation(0 to 0, 0 to 1, 2 to 2)
        assertEquals(setOf(0 to 1, 2 to 2), update.minus(old).pairs().toSet())
        assertEquals(setOf(0 to 0, 1 to 2, 0 to 1, 2 to 2), old.union(update).pairs().toSet())
    }

    @Test fun intersectionPreservesPairCorrelation() {
        val diagonal = relation(0 to 0, 1 to 1)
        val crossed = relation(0 to 1, 1 to 0)
        assertEquals(emptySet(), diagonal.intersect(crossed).pairs().toSet())
        assertEquals(setOf(0 to 0), diagonal.intersect(relation(0 to 0, 1 to 0)).pairs().toSet())
    }

    @Test fun emptyAndIdentityHaveTheirRelationalMeanings() {
        val value = relation(0 to 2, 1 to 0)
        val identity = FiniteRelation.identity(tags(0, 1, 2))
        assertEquals(value.pairs().toSet(), identity.compose(value).pairs().toSet())
        assertEquals(value.pairs().toSet(), value.compose(identity).pairs().toSet())
        assertEquals(emptySet(), value.compose(FiniteRelation.EMPTY).pairs().toSet())
        assertEquals(emptySet(), FiniteRelation.EMPTY.compose(value).pairs().toSet())
    }

    @Test fun laterInputAndBuilderMutationsDoNotChangePublishedRelations() {
        val domain = tags(0, 1)
        val identity = FiniteRelation.identity(domain)
        val builder = FiniteRelation.Builder()
        val row = tags(1, 2)
        builder.addRow(0, row)
        val published = builder.build()
        domain.clear(); row.clear(); builder.addRow(1, tags(0))
        assertEquals(setOf(0 to 0, 1 to 1), identity.pairs().toSet())
        assertEquals(setOf(0 to 1, 0 to 2), published.pairs().toSet())
        assertEquals(setOf(0 to 1, 0 to 2, 1 to 0), builder.build().pairs().toSet())
    }
}
