package parser.storage.sppf

import org.junit.jupiter.api.Test
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import org.ucfs.sppf.SppfStorage
import org.ucfs.sppf.node.InputRange
import org.ucfs.sppf.node.NonterminalType
import org.ucfs.sppf.node.RsmRange
import kotlin.test.assertEquals
import kotlin.test.assertSame

class FullSppfAlternativesTest {
    @Test
    fun manyCanonicalAlternativesRemainUnique() {
        val nt = Nonterminal("many")
        val start = RsmState(nt, isStart = true)
        val end = RsmState(nt, isFinal = true)
        val storage = SppfStorage<Int>()
        val input = InputRange(1, 3)
        val rootRange = RsmRange(start, end)
        val children = (0 until 130).map { index ->
            storage.addNode(input, RsmRange(start, RsmState(nt)), Term("label-$index"))
        }
        for (child in children) storage.addNonterminalNode(input, rootRange, start, child)
        for (child in children) storage.addNonterminalNode(input, rootRange, start, child)

        val root = storage.addNonterminalNode(input, rootRange, start, children.first())
        val alternatives = root.children.single { it.type is NonterminalType }.children
        assertEquals(130, alternatives.size)
        assertEquals(children.toSet(), alternatives.toSet())
    }

    @Test
    fun canonicalNonterminalRetainsBothDerivations() {
        val nt = Nonterminal("S")
        val start = RsmState(nt, isStart = true)
        val first = RsmState(nt)
        val second = RsmState(nt)
        val end = RsmState(nt, isFinal = true)
        val storage = SppfStorage<Int>()

        val a = storage.addNode(InputRange(1, 3), RsmRange(start, first), Term("a"))
        val b = storage.addNode(InputRange(1, 3), RsmRange(start, second), Term("b"))
        val root = storage.addNonterminalNode(InputRange(1, 3), RsmRange(start, end), start, a)
        val repeated = storage.addNonterminalNode(InputRange(1, 3), RsmRange(start, end), start, b)

        assertSame(root, repeated)
        assertSame(a, storage.addNode(InputRange(1, 3), RsmRange(start, first), Term("a")))
        val nonterminal = root.children.single { it.type is NonterminalType }
        assertEquals(setOf(a, b), nonterminal.children.toSet())
    }
}
