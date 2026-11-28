package parser.component

import org.junit.jupiter.api.Test
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.BatchedGll
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import org.ucfs.sppf.node.RangeSppfNode
import org.ucfs.sppf.node.TerminalType
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BatchedGllTest {
    private val a = Term("a")
    private val b = Term("b")

    private fun wrap(nt: Nonterminal): RsmState {
        val wrapper = Nonterminal("start")
        val entry = RsmState(wrapper, isStart = true)
        wrapper.startState = entry
        entry.addEdge(nt, RsmState(wrapper, isFinal = true))
        return entry
    }

    /** S -> a S b | epsilon. */
    private fun balanced(): RsmState {
        val s = Nonterminal("S")
        val entry = RsmState(s, isStart = true, isFinal = true)
        s.startState = entry
        val inside = RsmState(s)
        val close = RsmState(s)
        entry.addEdge(a, inside)
        inside.addEdge(s, close)
        close.addEdge(b, RsmState(s, isFinal = true))
        return wrap(s)
    }

    /** S -> S S | a, with left recursion and ambiguity. */
    private fun ambiguous(): RsmState {
        val s = Nonterminal("S")
        val entry = RsmState(s, isStart = true)
        val middle = RsmState(s)
        val end = RsmState(s, isFinal = true)
        s.startState = entry
        entry.addEdge(s, middle)
        middle.addEdge(s, end)
        entry.addEdge(a, end)
        return wrap(s)
    }

    private fun graph(vararg sources: Int) = InputGraph<Int, TerminalInputLabel>().apply {
        sources.forEach { addStartVertex(it) }
    }

    private fun pairs(roots: Set<RangeSppfNode<Int>>) =
        roots.map { it.inputRange!!.from to it.inputRange!!.to }.toSet()

    private fun origins(roots: Set<RangeSppfNode<Int>>): Set<Triple<Int, ITerminal, Int>> {
        val visited = Collections.newSetFromMap(IdentityHashMap<RangeSppfNode<Int>, Boolean>())
        val pending = ArrayDeque<RangeSppfNode<Int>>()
        val edges = mutableSetOf<Triple<Int, ITerminal, Int>>()
        pending.addAll(roots)
        while (pending.isNotEmpty()) {
            val node = pending.removeLast()
            if (!visited.add(node)) continue
            val type = node.type
            if (type is TerminalType<*>) {
                edges.add(Triple(node.inputRange!!.from, type.terminal, node.inputRange!!.to))
            }
            node.children.forEach { pending.addLast(it) }
        }
        return edges
    }

    /** Independent relational fixed point for the two literal test grammars, not GLL/RSM execution. */
    private fun oracle(
        input: InputGraph<Int, TerminalInputLabel>,
        isBalanced: Boolean,
    ): Map<Pair<Int, Int>, Set<Triple<Int, ITerminal, Int>>> {
        val edges = input.edges.flatMap { (from, outgoing) ->
            outgoing.map { Triple(from, it.label.terminal, it.targetVertex) }
        }
        val vertices = input.vertices + edges.flatMap { listOf(it.first, it.third) }
        val relation = mutableMapOf<Pair<Int, Int>, MutableSet<Triple<Int, ITerminal, Int>>>()
        if (isBalanced) {
            vertices.forEach { relation[it to it] = mutableSetOf() }
        } else {
            edges.filter { it.second == a }.forEach { edge ->
                relation.getOrPut(edge.first to edge.third) { mutableSetOf() }.add(edge)
            }
        }
        var changed: Boolean
        do {
            changed = false
            val previous = relation.mapValues { it.value.toSet() }
            fun derive(pair: Pair<Int, Int>, support: Set<Triple<Int, ITerminal, Int>>) {
                val known = relation[pair]
                if (known == null) {
                    relation[pair] = support.toMutableSet()
                    changed = true
                } else if (known.addAll(support)) changed = true
            }
            if (isBalanced) {
                // S(u,v) <- a(u,x), S(x,y), b(y,v), plus the epsilon seeds above.
                for (open in edges.filter { it.second == a }) {
                    for ((inner, support) in previous) {
                        if (open.third != inner.first) continue
                        for (close in edges.filter { it.second == b && it.first == inner.second }) {
                            derive(open.first to close.third, support + open + close)
                        }
                    }
                }
            } else {
                // S(u,v) <- a(u,v) | S(u,x), S(x,v).
                for ((left, leftSupport) in previous) {
                    for ((right, rightSupport) in previous) {
                        if (left.second == right.first) {
                            derive(left.first to right.second, leftSupport + rightSupport)
                        }
                    }
                }
            }
        } while (changed)
        return relation.filterKeys { it.first in input.startVertices }.mapValues { it.value.toSet() }
    }

    @Test
    fun rejectsNonPositiveBatchSizeEvenWithNoSources() {
        for (size in listOf(0, -1)) {
            assertFailsWith<IllegalArgumentException> {
                BatchedGll.forEachBatch(balanced(), graph(), size) { error("No callback expected") }
            }
        }
    }

    @Test
    fun noSourcesProduceNoCallbacks() {
        var callbacks = 0
        BatchedGll.forEachBatch(balanced(), graph(), 1) { callbacks++ }
        assertEquals(0, callbacks)
    }

    @Test
    fun explicitQuerySourcesDoNotMutateOriginalStarts() {
        val input = graph(3)
        input.addEdge(0, TerminalInputLabel(a), 1)
        input.addEdge(1, TerminalInputLabel(b), 2)
        input.addEdge(3, TerminalInputLabel(a), 4)
        input.addEdge(4, TerminalInputLabel(b), 5)
        val answer = mutableSetOf<Pair<Int, Int>>()
        BatchedGll.forEachBatch(balanced(), input, setOf(0), 1) { roots ->
            answer.addAll(pairs(roots))
        }
        assertEquals(setOf(0 to 0, 0 to 2), answer)
        assertEquals(setOf(3), input.startVertices)
    }

    @Test
    fun everySourceAppearsOnceAndBatchSizeIsRespected() {
        val input = graph(0, 1, 2, 3, 4)
        val batches = mutableListOf<Set<Int>>()
        BatchedGll.forEachBatch(balanced(), input, 2) { roots ->
            batches.add(roots.map { it.inputRange!!.from }.toSet())
        }
        assertEquals(listOf(2, 2, 1), batches.map { it.size })
        assertEquals(setOf(0, 1, 2, 3, 4), batches.flatten().toSet())
        assertEquals(5, batches.flatten().size)
        assertEquals(setOf(0, 1, 2, 3, 4), input.startVertices)
    }

    @Test
    fun nonSourceVerticesRemainVisibleAndOriginEdgesArePreserved() {
        val input = graph(0, 3)
        input.addEdge(0, TerminalInputLabel(a), 1)
        input.addEdge(1, TerminalInputLabel(b), 2)
        input.addEdge(3, TerminalInputLabel(a), 4)
        input.addEdge(4, TerminalInputLabel(b), 5)
        input.addEdge(8, TerminalInputLabel(a), 9) // Unreachable from the query sources.
        val startsBefore = input.startVertices.toSet()
        val edgesBefore = input.edges.mapValues { it.value.toList() }
        val answer = mutableSetOf<Pair<Int, Int>>()
        val support = mutableSetOf<Triple<Int, ITerminal, Int>>()
        BatchedGll.forEachBatch(balanced(), input, 1) { roots ->
            answer.addAll(pairs(roots))
            support.addAll(origins(roots))
        }
        assertEquals(setOf(0 to 0, 0 to 2, 3 to 3, 3 to 5), answer)
        val expectedSupport: Set<Triple<Int, ITerminal, Int>> =
            setOf(Triple(0, a, 1), Triple(1, b, 2), Triple(3, a, 4), Triple(4, b, 5))
        assertEquals(expectedSupport, support)
        assertEquals(startsBefore, input.startVertices)
        assertEquals(edgesBefore, input.edges)
    }

    @Test
    fun callbackFailureStopsBeforeTheNextBatch() {
        val input = graph(0, 1, 2)
        val failure = IllegalStateException("consumer failed")
        var calls = 0
        val observed = assertFailsWith<IllegalStateException> {
            BatchedGll.forEachBatch(balanced(), input, 1) {
                calls++
                throw failure
            }
        }
        assertSame(failure, observed)
        assertEquals(1, calls)
        assertEquals(setOf(0, 1, 2), input.startVertices)
    }

    @Test
    fun nullableRepeatedCallsKeepLateReturnResults() {
        // Scott2016 scheduling counterexample: S -> A A c, A -> B, B -> epsilon.
        val nullable = Nonterminal("B")
        nullable.startState = RsmState(nullable, isStart = true, isFinal = true)
        val alias = Nonterminal("A")
        alias.startState = RsmState(alias, isStart = true)
        alias.startState.addEdge(nullable, RsmState(alias, isFinal = true))
        val s = Nonterminal("S")
        s.startState = RsmState(s, isStart = true)
        val first = RsmState(s)
        val second = RsmState(s)
        s.startState.addEdge(alias, first)
        first.addEdge(alias, second)
        val c = Term("c")
        second.addEdge(c, RsmState(s, isFinal = true))
        val input = graph(0, 2)
        input.addEdge(0, TerminalInputLabel(c), 1)
        input.addEdge(2, TerminalInputLabel(c), 3)
        val answer = mutableSetOf<Pair<Int, Int>>()
        BatchedGll.forEachBatch(wrap(s), input, 1) { answer.addAll(pairs(it)) }
        assertEquals(setOf(0 to 1, 2 to 3), answer)
    }

    @Test
    fun sourcesSharingRecursiveCyclicWorkKeepAllSupportingEdges() {
        val input = graph(0, 3)
        val expectedSupport: Set<Triple<Int, ITerminal, Int>> = setOf(
            Triple(0, a, 1), Triple(3, a, 1), Triple(1, a, 2),
            Triple(2, b, 4), Triple(4, b, 5), Triple(1, a, 1), Triple(4, b, 4),
        )
        expectedSupport.forEach { input.addEdge(it.first, TerminalInputLabel(it.second), it.third) }
        input.addEdge(6, TerminalInputLabel(a), 7)
        input.addEdge(7, TerminalInputLabel(b), 8) // An accepted path outside the source universe.
        val expectedPairs = setOf(0 to 0, 0 to 4, 0 to 5, 3 to 3, 3 to 4, 3 to 5)
        val independent = oracle(input, isBalanced = true)
        assertEquals(expectedPairs, independent.keys)
        assertEquals(expectedSupport, independent.values.flatten().toSet())
        for (size in listOf(1, 2)) {
            val answer = mutableSetOf<Pair<Int, Int>>()
            val support = mutableSetOf<Triple<Int, ITerminal, Int>>()
            BatchedGll.forEachBatch(balanced(), input, size) {
                answer.addAll(pairs(it))
                support.addAll(origins(it))
            }
            assertEquals(expectedPairs, answer)
            assertEquals(expectedSupport, support)
        }
    }

    @Test
    fun cyclicGraphsAgreeWithSingleContextForPairsAndProvenance() {
        val random = Random(31)
        var nonTrivialAnswers = 0
        repeat(12) { iteration ->
            val start = if (iteration % 2 == 0) balanced() else ambiguous()
            val input = graph(0, 1, 2, 3)
            val terms = if (iteration % 2 == 0) listOf(a, b) else listOf(a)
            repeat(9) {
                input.addEdge(random.nextInt(4), TerminalInputLabel(terms.random(random)), random.nextInt(4))
            }
            val baseline = Gll.gll(start, input).parse()
            val independent = oracle(input, isBalanced = iteration % 2 == 0)
            val expectedPairs = independent.keys
            val expectedOrigins = independent.values.flatten().toSet()
            assertEquals(expectedPairs, pairs(baseline), "single-context oracle graph=$iteration")
            assertEquals(expectedOrigins, origins(baseline), "single-context origin oracle graph=$iteration")
            if (expectedPairs.any { it.first != it.second }) nonTrivialAnswers++
            for (size in listOf(1, 2, 8)) {
                for (reachOnly in listOf(false, true)) {
                    val answer = mutableSetOf<Pair<Int, Int>>()
                    val support = mutableSetOf<Triple<Int, ITerminal, Int>>()
                    BatchedGll.forEachBatch(start, input, size, reachOnly) { roots ->
                        answer.addAll(pairs(roots))
                        if (!reachOnly) support.addAll(origins(roots))
                    }
                    assertEquals(expectedPairs, answer, "graph=$iteration batch=$size reachOnly=$reachOnly")
                    if (!reachOnly) assertEquals(expectedOrigins, support, "origin graph=$iteration batch=$size")
                }
            }
        }
        assertTrue(nonTrivialAnswers >= 6, "The oracle comparisons must include non-reflexive answers")
    }
}
