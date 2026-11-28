package parser.input

import org.junit.jupiter.api.Test
import org.ucfs.input.ILabel
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.*

class RsmTerminalLookupTest {
    private class Counter(var equalities: Int = 0)
    private class Name(val value: String, val counter: Counter) {
        override fun equals(other: Any?): Boolean {
            counter.equalities++
            return other is Name && value == other.value
        }
        override fun hashCode() = value.hashCode()
        override fun toString() = value
    }
    private fun root(body: Nonterminal): RsmState {
        val nt = Nonterminal("root"); nt.startState = RsmState(nt, isStart = true)
        nt.startState.addEdge(body, RsmState(nt, isFinal = true))
        return nt.startState
    }
    @Test fun sparseOrdinaryEdgesDoNotScanTheWholeGrammarAlphabetPerDescriptor() {
        for (reach in listOf(false, true)) {
            val count = Counter(); val body = Nonterminal("A")
            body.startState = RsmState(body, isStart = true, isFinal = true)
            repeat(5000) { body.startState.addEdge(Term(Name("noise$it", count)), body.startState) }
            body.startState.addEdge(Term(Name("n", count)), body.startState)
            val start = root(body)
            val graph = InputGraph<Int, TerminalInputLabel>().apply {
                addStartVertex(0)
                for (i in 0 until 64) addEdge(i, TerminalInputLabel(Term(Name("n", count))), i + 1)
            }
            count.equalities = 0
            val pairs = Gll.gll(start, graph, reach).parse().map { it.inputFrom to it.inputTo }.toSet()
            assertEquals((0..64).mapTo(mutableSetOf()) { 0 to it }, pairs)
            println("RsmTerminalLookup reach=$reach equalities=${count.equalities} pairs=${pairs.size}")
            assertTrue(count.equalities < 20_000, "repeated linear search used ${count.equalities} equalities")
        }
    }
    @Test fun ordinaryDuplicateLabelsKeepTheFirstTransitionEvenWhenOnlyTheSecondAccepts() {
        for (reach in listOf(false, true)) for (firstAccepts in listOf(false, true)) {
            val body = Nonterminal("A"); body.startState = RsmState(body, isStart = true)
            body.startState.addEdge(Term("n"), RsmState(body, isFinal = firstAccepts))
            body.startState.addEdge(Term("n"), RsmState(body, isFinal = !firstAccepts))
            val graph = InputGraph<Int, TerminalInputLabel>().apply {
                addStartVertex(0); addEdge(0, TerminalInputLabel(Term("n")), 1)
            }
            val expected = if (firstAccepts) setOf(0 to 1) else emptySet()
            assertEquals(expected, Gll.gll(root(body), graph, reach).parse().map { it.inputFrom to it.inputTo }.toSet())
        }
    }
    @Test fun nullUnknownAndHashCollidingInputLabelsStayDistinct() {
        assertEquals("Aa".hashCode(), "BB".hashCode())
        for (reach in listOf(false, true)) {
            val body = Nonterminal("A"); body.startState = RsmState(body, isStart = true)
            body.startState.addEdge(Term("Aa"), RsmState(body))
            body.startState.addEdge(Term("BB"), RsmState(body, isFinal = true))
            val graph = InputGraph<Int, ILabel>().apply {
                addStartVertex(0)
                addEdge(0, TerminalInputLabel(Term("Aa")), 1)
                addEdge(0, TerminalInputLabel(Term("BB")), 2)
                addEdge(0, TerminalInputLabel(Term("unknown")), 3)
                addEdge(0, object : ILabel {
                    override val terminal: ITerminal? = null
                    override fun equals(other: Any?) = this === other
                    override fun hashCode() = System.identityHashCode(this)
                }, 4)
            }
            assertEquals(setOf(0 to 2), Gll.gll(root(body), graph, reach).parse().map { it.inputFrom to it.inputTo }.toSet())
        }
    }
    @Test fun grammarEditsBeforeParsingAndBetweenFreshContextsRemainVisible() {
        for (reach in listOf(false, true)) {
            val body = Nonterminal("A"); body.startState = RsmState(body, isStart = true)
            val accepted = RsmState(body, isFinal = true)
            body.startState.addEdge(Term("wrong"), accepted)
            val start = root(body)
            val graph = InputGraph<Int, TerminalInputLabel>().apply {
                addStartVertex(0); addEdge(0, TerminalInputLabel(Term("n")), 1)
                addEdge(0, TerminalInputLabel(Term("m")), 2)
            }
            val first = Gll.gll(start, graph, reach)
            body.startState.terminalEdgesStorage.clear(); body.startState.addEdge(Term("n"), accepted)
            assertEquals(setOf(0 to 1), first.parse().map { it.inputFrom to it.inputTo }.toSet())
            body.startState.terminalEdgesStorage.clear(); body.startState.addEdge(Term("m"), accepted)
            assertEquals(setOf(0 to 2), Gll.gll(start, graph, reach).parse().map { it.inputFrom to it.inputTo }.toSet())
        }
    }
}
