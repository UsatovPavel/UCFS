package parser.boundary

import org.ucfs.grammar.combinator.Grammar
import org.ucfs.grammar.combinator.regexp.*
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.parser.boundary.boundaryPairs
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.random.Random
import kotlin.test.*

class BoundaryTest {
    private val open = Term("(")
    private val close = Term(")")
    private val left = Term("[")
    private val right = Term("]")
    private val normal = Term("-")
    private val grammar = run {
        val d = Nonterminal("D")
        val body = RsmState(d, true, true).also { d.startState = it }
        val end = RsmState(d, isFinal = true)
        fun call(next: RsmState) = RsmState(d).apply { addEdge(d, next) }
        body.addEdge(normal, call(end))
        for ((a, b) in listOf(open to close, left to right)) {
            body.addEdge(a, call(RsmState(d).apply { addEdge(b, call(end)) }))
        }
        val root = Nonterminal("root")
        RsmState(root, true).apply {
            root.startState = this
            addEdge(d, RsmState(root, isFinal = true))
        }
    }

    private class Graph : InputGraph<Int, TerminalInputLabel>() {
        fun arc(x: Int, label: Term<String>, y: Int) = addEdge(x, TerminalInputLabel(label), y)
    }

    @Test fun onlyUnmatchedBoundarySymbolsCanUseLoops() {
        fun accepts(word: String): Boolean {
            val g = Graph()
            g.addStartVertex(0)
            word.forEachIndexed { i, c -> g.arc(i, Term(c.toString()), i + 1) }
            return boundaryPairs(grammar, g, mapOf(0 to setOf(open)), mapOf(word.length to setOf(close))).isNotEmpty()
        }
        assertTrue(accepts("))[](("))
        assertTrue(accepts("-"))
        assertTrue(accepts("(".repeat(100)))
        assertFalse(accepts("(]"))
        assertFalse(accepts("[)"))
        assertFalse(accepts("]("))
        assertFalse(accepts("["))
    }

    @Test fun compareWithExplicitLoopsOnSharedCyclicGraphs() {
        val random = Random(82)
        val starts = mapOf(0 to setOf(open), 1 to setOf(left))
        val ends = mapOf(5 to setOf(close), 6 to setOf(right), 7 to emptySet())
        val labels = listOf(open, close, left, right, normal)
        repeat(100) {
            val g = Graph()
            starts.keys.forEach(g::addStartVertex)
            repeat(15) { g.arc(random.nextInt(5), labels.random(random), random.nextInt(2, 8)) }
            val actual = boundaryPairs(grammar, g, starts, ends)
            for ((v, loops) in starts + ends) for (label in loops) g.arc(v, label, v)
            val expected = Gll.gll(grammar, g).parse().map { it.inputRange!! }
                .filter { it.to in ends }.map { it.from to it.to }.toSet()
            assertEquals(expected, actual, "case $it")
        }
    }

    @Test fun grammarDslAndIndependentBoundaryMasks() {
        val wrapped = object : Grammar() {
            val D by Nt().asStart()
            init { D /= Epsilon or (normal * D) or (open * D * close * D) }
        }.rsm
        val g = Graph()
        g.addStartVertex(0)
        g.addStartVertex(1)
        g.arc(0, close, 2)
        g.arc(1, close, 2)
        g.arc(2, open, 3)
        g.arc(2, open, 4)
        val starts = mapOf(0 to setOf(open), 1 to setOf(normal))
        val ends = mapOf(3 to setOf(close), 4 to emptySet())
        assertEquals(setOf(0 to 3), boundaryPairs(wrapped, g, starts, ends))
    }

    @Test fun rejectInvalidPortsAndGrammar() {
        val g = Graph()
        g.addStartVertex(0)
        val starts = mapOf(0 to setOf(open))
        val ends = mapOf(1 to setOf(close))
        assertFailsWith<IllegalArgumentException> { boundaryPairs(grammar, g, ends, starts) }
        assertFailsWith<IllegalArgumentException> { boundaryPairs(grammar, g, starts, mapOf(1 to setOf(open))) }
        g.arc(1, normal, 0)
        assertFailsWith<IllegalArgumentException> { boundaryPairs(grammar, g, starts, ends) }
        g.edges.clear()
        grammar.addEdge(normal, grammar)
        assertFailsWith<IllegalArgumentException> { boundaryPairs(grammar, g, starts, ends) }
    }
}
