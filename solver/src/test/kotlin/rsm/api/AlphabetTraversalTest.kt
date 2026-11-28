package rsm.api

import org.junit.jupiter.api.Test
import org.ucfs.grammar.combinator.regexp.Alternative
import org.ucfs.grammar.combinator.regexp.Concat
import org.ucfs.grammar.combinator.regexp.Epsilon
import org.ucfs.grammar.combinator.regexp.Empty
import org.ucfs.grammar.combinator.regexp.Many
import org.ucfs.grammar.combinator.regexp.Regexp
import org.ucfs.rsm.symbol.Term
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.random.Random

class AlphabetTraversalTest {
    @Test
    fun firstSymbolsNeverOmitANonemptyDerivative() {
        val symbols = listOf(Term("a"), Term("b"), Term("c"))
        val random = Random(1204)
        fun expression(depth: Int): Regexp {
            if (depth == 0) return when (random.nextInt(5)) {
                0 -> Empty
                1 -> Epsilon
                else -> symbols[random.nextInt(symbols.size)]
            }
            return when (random.nextInt(4)) {
                0 -> Alternative(expression(depth - 1), expression(depth - 1))
                1 -> Concat(expression(depth - 1), expression(depth - 1))
                2 -> Many(expression(depth - 1))
                else -> expression(0)
            }
        }
        repeat(300) {
            val regex = expression(4)
            val first = regex.getFirstSymbols()
            for (symbol in symbols) {
                if (regex.derive(symbol) !is Empty) {
                    assertTrue(symbol in first, "derivative omitted for $symbol in $regex")
                }
            }
        }
    }

    @Test
    fun firstSymbolsIncludeTailOnlyWhenHeadAcceptsEpsilon() {
        val a = Term("a")
        val b = Term("b")
        val c = Term("c")
        assertEquals(listOf(a), Concat(a, b).getFirstSymbols().toList())
        assertEquals(listOf(a, b, c),
            Alternative(Concat(Alternative(Epsilon, a), b), c).getFirstSymbols().toList())
    }

    @Test
    fun deeplyNestedExpressionKeepsAlphabetAndFirstOccurrenceOrder() {
        val a = Term("a")
        val b = Term("b")
        val c = Term("c")
        var regex: Regexp = Concat(a, b)
        repeat(10_000) { regex = Alternative(regex, if (it % 2 == 0) c else a) }

        assertEquals(listOf(a, b, c), regex.getAlphabet().toList())
        assertEquals(listOf(a, c), regex.getFirstSymbols().toList())
    }
}
