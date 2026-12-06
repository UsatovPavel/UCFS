package parser.relation.returns

import org.junit.jupiter.api.Test
import org.ucfs.input.FiniteDomainTerminalIndex
import org.ucfs.input.FiniteDomainTerminalSetInput
import org.ucfs.input.FiniteDomainTerminalSetMatcher
import org.ucfs.parser.Gll
import org.ucfs.input.relation.FiniteRelation
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** All productive return labels must share lookup work while retaining the literal answers. */
class RelationalProductiveReturnSetCostTest {
    // Break caught: all128 return labels exist; a negative-label index alone cannot fold4096lookups.
    @Test fun allProductiveMandatoryReturnsUseExactTransferUnionPerCompletion() {
        val root = Nonterminal("productive-return-set-root")
        val start = RsmState(root, isStart = true).also { root.startState = it }
        val finish = RsmState(root, isFinal = true)
        val child = Nonterminal("productive-return-set-child")
        child.startState = RsmState(child, isStart = true).also {
            it.addEdge(Term("body"), RsmState(child, isFinal = true))
        }
        val resumeLabels = (0 until 128).associate { Term("resume$it") as ITerminal to it }
        for (terminal in resumeLabels.keys) {
            val slot = RsmState(root).also { it.addEdge(terminal, finish) }
            start.addEdge(child, slot)
        }
        fun tags() = BitSet().apply { set(0); set(1); set(2) }
        val identity = FiniteRelation.identity(tags())
        var singleQueries = 0
        var setQueries = 0
        var busy = false
        fun cursor(action: () -> Unit) {
            check(!busy) { "input cursor reentered" }
            busy = true
            try { action() } finally { busy = false }
        }
        val input = object : FiniteDomainTerminalSetInput<Int>, FiniteDomainTerminalIndex<Int> {
            override fun domain(vertex: Int): BitSet {
                require(vertex == 0 || vertex in 1..32 || vertex in 1001..1032)
                return tags()
            }
            override fun preferTerminalEnumeration(vertex: Int, terminalCount: Int) = false
            override fun forEachTerminal(vertex: Int, visit: (ITerminal) -> Unit) =
                error("all labels exist; the provider declined enumeration")

            override fun forEachMatching(vertex: Int, terminal: ITerminal,
                                         visit: (Int, FiniteRelation) -> Unit) {
                singleQueries++
                cursor {
                    if (vertex == 0 && terminal == Term("body"))
                        for (end in 1..32) visit(end, identity)
                    if (vertex in 1..32 && terminal in resumeLabels) visit(vertex + 1000, identity)
                }
            }

            override fun newTerminalSetMatcher() = object : FiniteDomainTerminalSetMatcher<Int> {
                private val labels = HashSet<ITerminal>()
                private val selectedResume = BitSet()
                private var body = false
                override fun contains(terminal: ITerminal): Boolean = terminal in labels
                override fun add(terminal: ITerminal): Boolean {
                    check(!busy)
                    if (!labels.add(terminal)) return false
                    resumeLabels[terminal]?.let { selectedResume.set(it) }
                    if (terminal == Term("body")) body = true
                    return true
                }
                override fun forEachMatching(vertex: Int, visit: (Int, FiniteRelation) -> Unit) {
                    setQueries++
                    cursor {
                        if (vertex == 0 && body) for (end in 1..32) visit(end, identity)
                        // All selected labels have the same transfer and target. No per-label loop.
                        if (vertex in 1..32 && !selectedResume.isEmpty) visit(vertex + 1000, identity)
                    }
                }
            }
        }
        val targets = (1001..1032).toSet()
        val literal = targets.associate { (0 to it) to setOf(0 to 0, 1 to 1, 2 to 2) }
        val parser = Gll.gllWithRelations(start, input, setOf(0), targets)
        // A second parse must construct a fresh grouping context, not reuse a spent matcher cache.
        repeat(2) {
            singleQueries = 0
            setQueries = 0
            assertEquals(literal, parser.parse().mapValues { it.value.pairs().toSet() })
            println("productive-return-set single=$singleQueries set=$setQueries")
            assertTrue(singleQueries + setQueries <= 68,
                "productive labels still caused $singleQueries single and $setQueries set lookups")
        }
    }
}
