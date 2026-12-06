package parser.storage.sppf

import org.junit.jupiter.api.Test
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import org.ucfs.sppf.SppfStorage
import org.ucfs.sppf.node.*
import kotlin.test.*

class Pr50SppfStorageTest {
    private val symbol = Nonterminal("S")
    private val start = RsmState(symbol, isStart = true)
    private val middle = RsmState(symbol)
    private val end = RsmState(symbol, isFinal = true)

    @Test
    fun fullStorageSpecializesLeafBinaryAndAlternativeNodes() {
        val storage = SppfStorage<Int>()
        val left = storage.addNode(InputRange(0, 1), RsmRange(start, middle), Term("a"))
        val right = storage.addNode(InputRange(1, 2), RsmRange(middle, end), Term("b"))
        val combined = storage.addIntermediateNode(left, right)
        assertEquals("VariadicSppfNode", left.javaClass.simpleName)
        assertEquals("LeafSppfNode", left.childSnapshot().single().javaClass.simpleName)
        val binary = combined.childSnapshot().single()
        assertEquals("BinarySppfNode", binary.javaClass.simpleName)
        assertEquals(listOf(left, right), binary.childSnapshot())
        assertSame(combined, storage.addIntermediateNode(left, right))
    }

    @Test
    fun childMembershipUsesReferenceIdentity() {
        val parent = RangeSppfNode(InputRange(0, 2), RsmRange(start, end), Range)
        val first = RangeSppfNode(InputRange(0, 1), RsmRange(start, middle), Range)
        val equalButDistinct = first.copy()
        assertEquals(first, equalButDistinct)
        assertNotSame(first, equalButDistinct)
        assertTrue(parent.addChild(first, knownDistinct = false))
        assertTrue(parent.addChild(equalButDistinct, knownDistinct = false))
        assertFalse(parent.addChild(first, knownDistinct = false))
        assertEquals(2, parent.childCount())
    }

    @Test
    fun storageCanonicalizesChildrenBeforeReferenceMembership() {
        val storage = SppfStorage<Int>()
        val bounds = RsmRange(start, middle)
        val first = storage.addNode(InputRange(0, 1), bounds, Term("a"))
        val repeated = storage.addNode(InputRange(0, 1), bounds, Term("a"))
        assertSame(first, repeated)
        assertSame(first.childSnapshot().single(), repeated.childSnapshot().single())
        val root = storage.addNonterminalNode(InputRange(0, 2), RsmRange(start, end), start, first)
        storage.addNonterminalNode(InputRange(0, 2), RsmRange(start, end), start, repeated)
        assertEquals(1, root.childSnapshot().single().childCount())
    }

    @Test
    fun childIndexKeepsIdentityMembershipAfterSixtyFourAlternatives() {
        val storage = SppfStorage<Int>()
        val input = InputRange(0, 2)
        val range = RsmRange(start, end)
        val children = (0 until 70).map { index ->
            storage.addNode(input, RsmRange(start, RsmState(symbol)), Term("alt-$index"))
        }
        for (child in children) storage.addNonterminalNode(input, range, start, child)
        val equalButDistinct = children.first().copy()
        assertEquals(children.first(), equalButDistinct)
        assertNotSame(children.first(), equalButDistinct)
        val root = storage.addNonterminalNode(input, range, start, equalButDistinct)
        val alternatives = root.childSnapshot().single().childSnapshot()
        assertEquals(71, alternatives.size)
        assertTrue(alternatives.any { it === equalButDistinct })
        storage.addNonterminalNode(input, range, start, equalButDistinct)
        assertEquals(71, root.childSnapshot().single().childCount())
        root.childSnapshot().single().children.removeAt(0)
        storage.addNonterminalNode(input, range, start, children.first())
        val rebuilt = root.childSnapshot().single().childSnapshot()
        assertEquals(71, rebuilt.size)
        assertTrue(rebuilt.any { it === equalButDistinct })
        assertTrue(rebuilt.any { it === children.first() })
    }

    @Test
    fun legacyMutableChildrenRemainConnectedAfterReadingSpecializedNodes() {
        val storage = SppfStorage<Int>()
        val first = storage.addNode(InputRange(0, 2), RsmRange(start, middle), Term("a"))
        val second = storage.addNode(InputRange(0, 2), RsmRange(middle, end), Term("b"))
        val root = storage.addNonterminalNode(InputRange(0, 2), RsmRange(start, end), start, first)
        val node = root.childSnapshot().single()
        val legacyList = node.children
        storage.addNonterminalNode(InputRange(0, 2), RsmRange(start, end), start, second)
        assertEquals(legacyList, node.children)
        assertEquals(listOf(first, second), legacyList)
        legacyList.remove(first)
        assertEquals(listOf(second), node.childSnapshot())
    }
}
