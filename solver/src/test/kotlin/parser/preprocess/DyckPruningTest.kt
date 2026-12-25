package parser.preprocess

import org.ucfs.grammar.combinator.Grammar
import org.ucfs.grammar.combinator.regexp.*
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.parser.preprocess.pruneDyck
import org.ucfs.rsm.symbol.Term
import kotlin.random.Random
import kotlin.test.*

class DyckPruningTest {
    private val a = Term("(")
    private val b = Term("[")
    private val x = Term(")")
    private val y = Term("]")
    private val n = Term("-")
    private val pairs = mapOf(a to x, b to y)
    private val grammar = object : Grammar() {
        val D by Nt().asStart()
        init { D /= Epsilon or (n * D) or (a * D * x * D) or (b * D * y * D) }
    }.rsm

    private class Graph : InputGraph<Int, TerminalInputLabel>() {
        fun arc(u: Int, label: Term<String>, v: Int) = addEdge(u, TerminalInputLabel(label), v)
    }

    private fun answers(graph: InputGraph<Int, TerminalInputLabel>, targets: Set<Int>) =
        Gll.gll(grammar, graph).parse().map { it.inputRange!! }
            .filter { it.to in targets }.map { it.from to it.to }.toSet()

    @Test fun removesDeadBranchButRetainsParallelEdgesLoopsAndIsolatedStarts() {
        val g = Graph()
        g.addStartVertex(-7)
        g.addStartVertex(42)
        g.arc(-7, a, 11)
        g.arc(11, n, 11)
        repeat(2) { g.arc(11, x, 1000) }
        g.arc(-7, b, 13)
        g.arc(13, x, 1000)
        val targets = setOf(42, 1000)
        val filtered = g.pruneDyck(targets, pairs)
        assertEquals(6, g.edges.values.sumOf { it.size })
        assertEquals(4, filtered.edges.values.sumOf { it.size })
        assertEquals(setOf(-7 to 1000, 42 to 42), answers(filtered, targets))
        assertEquals(answers(g, targets), answers(filtered, targets))
    }

    @Test fun nestedAndCyclicGraphsPreserveEveryRequestedGllPair() {
        val labels = listOf(a, b, x, y, n)
        val targets = setOf(0, 5, 6)
        repeat(100) { seed ->
            val random = Random(seed)
            val g = Graph()
            g.addStartVertex(0)
            g.addStartVertex(1)
            repeat(17) { g.arc(random.nextInt(7), labels.random(random), random.nextInt(7)) }
            val expected = answers(g, targets)
            for (buckets in listOf(1, 8)) {
                assertEquals(expected, answers(g.pruneDyck(targets, pairs, buckets), targets), "seed=$seed")
            }
        }
    }

    @Test fun emptyTargetsAndInvalidAlphabets() {
        val g = Graph()
        g.addStartVertex(0)
        g.arc(0, a, 1)
        assertTrue(g.pruneDyck(emptySet(), pairs).edges.isEmpty())
        assertFailsWith<IllegalArgumentException> { g.pruneDyck(setOf(1), mapOf(a to x, b to x)) }
        assertFailsWith<IllegalArgumentException> { g.pruneDyck(setOf(1), mapOf(a to a)) }
        assertFailsWith<IllegalArgumentException> { g.pruneDyck(setOf(1), pairs, 32) }
    }
}
