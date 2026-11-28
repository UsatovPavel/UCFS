package parser.component

import org.junit.jupiter.api.Test
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.ComponentGll
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.IdentityHashMap
import java.util.Random
import kotlin.test.*

/** Independent small relation fixed point, not the GLL scheduler or SCC helper. */
class ComponentGllDifferentialTest {
    private fun oracle(states: List<RsmState>, graph: InputGraph<Int, TerminalInputLabel>): Set<Pair<Int, Int>> {
        val indices = IdentityHashMap<RsmState, Int>()
        states.forEachIndexed { i, state -> indices[state] = i }
        val relation = Array(states.size) { Array(4) { BooleanArray(4) } }
        states.forEachIndexed { s, state -> if (state.isFinal) repeat(4) { relation[s][it][it] = true } }
        var changed: Boolean
        do {
            changed = false
            for ((s, state) in states.withIndex()) for (from in 0..3) {
                for (transition in state.terminalEdgesStorage) {
                    val tail = relation[indices.getValue(transition.destinationState)]
                    for (edge in graph.getEdges(from)) if (edge.label.terminal == transition.symbol) {
                        for (end in 0..3) if (tail[edge.targetVertex][end] && !relation[s][from][end]) {
                            relation[s][from][end] = true; changed = true
                        }
                    }
                }
                for (transition in state.nonterminalEdgesStorage) {
                    val child = relation[indices.getValue((transition.symbol as Nonterminal).startState)]
                    val tail = relation[indices.getValue(transition.destinationState)]
                    for (middle in 0..3) if (child[from][middle]) for (end in 0..3) {
                        if (tail[middle][end] && !relation[s][from][end]) {
                            relation[s][from][end] = true; changed = true
                        }
                    }
                }
            }
        } while (changed)
        return buildSet {
            for (from in graph.getInputStartVertices()) for (to in 0..3) if (relation[0][from][to]) add(from to to)
        }
    }

    @Test fun hundredRecursiveRsmGraphsMatchIndependentClosureAndOrdinaryGllInFourPolicies() {
        val flags = listOf("ucfs.reach.compact", "ucfs.reach.endpoint-pops", "ucfs.gll.return-lookahead",
            "ucfs.gll.return-terminal-step", "ucfs.gll.grouped-returns", "ucfs.gll.prefix-scc",
            "ucfs.gll.share-completion-ends", "ucfs.reach.factor-empty-keys", "ucfs.gll.accepted-columns",
            "ucfs.gll.return-log-cursors", "ucfs.gll.bulk-leaf-replay")
        val old = flags.associateWith { System.getProperty(it) }
        val random = Random(20261123)
        try {
            repeat(100) { case ->
                val boxes = List(2) { Nonterminal("random-$case-$it") }
                val body = boxes.map { box ->
                    val start = RsmState(box, isStart = true, isFinal = random.nextBoolean())
                    box.startState = start
                    listOf(start, RsmState(box, isFinal = true))
                }
                for (box in body) for (state in box) {
                    for (label in listOf("a", "b")) if (random.nextBoolean()) state.addEdge(Term(label), box[random.nextInt(2)])
                    for (callee in boxes) if (random.nextBoolean()) state.addEdge(callee, box[random.nextInt(2)])
                }
                val wrapper = Nonterminal("random-root-$case")
                wrapper.startState = RsmState(wrapper, isStart = true)
                val final = RsmState(wrapper, isFinal = true)
                wrapper.startState.addEdge(boxes[0], final)
                val states = listOf(wrapper.startState, final) + body.flatten()
                val graph = InputGraph<Int, TerminalInputLabel>().apply {
                    repeat(4) { addVertex(it); if (random.nextBoolean()) addStartVertex(it) }
                    repeat(9) { addEdge(random.nextInt(4), TerminalInputLabel(Term(if (random.nextBoolean()) "a" else "b")), random.nextInt(4)) }
                }
                val expected = oracle(states, graph)
                flags.forEach { System.setProperty(it, "false") }
                val full = Gll.gll(wrapper.startState, graph).parse().map { it.inputFrom to it.inputTo }.toSet()
                assertEquals(expected, full, "ordinary full GLL case $case")
                for (policy in 0..3) {
                    flags.forEach { System.setProperty(it,
                        (when (it) {
                            "ucfs.gll.return-log-cursors" -> policy >= 2
                            "ucfs.gll.bulk-leaf-replay" -> policy == 3
                            else -> policy > 0
                        }).toString()) }
                    val pairs = ArrayList<Pair<Int, Int>>()
                    val summary = ComponentGll.forEachPair(wrapper.startState, graph) { a, b -> pairs.add(a to b) }
                    assertEquals(expected, pairs.toSet(), "component case $case policy=$policy")
                    assertEquals(expected.size, pairs.size, "duplicate root case $case")
                    assertEquals(0L, summary.remainingHandled)
                    assertEquals(0L, summary.remainingCompletionEndpoints)
                    assertEquals(0L, summary.remainingDeferredEndpoints)
                    assertEquals(0, summary.retainedRootRanges)
                }
            }
        } finally {
            old.forEach { (key, value) -> if (value == null) System.clearProperty(key) else System.setProperty(key, value) }
        }
    }
}
