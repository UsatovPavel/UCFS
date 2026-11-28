package parser.continuation

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import parser.storage.descriptor.handledDescriptorsForProbe

class ReturnLookaheadTest {
    /** Cost comparisons must change lookahead alone, even with global step enabled. */
    private fun <T> withoutReturnTerminalStep(body: () -> T): T {
        val key = "ucfs.gll.return-terminal-step"
        val previous = System.getProperty(key)
        try { System.setProperty(key, "false"); return body() }
        finally { if (previous == null) System.clearProperty(key) else System.setProperty(key, previous) }
    }
    private fun wrap(nt: Nonterminal): RsmState {
        val w = Nonterminal("start")
        w.startState = RsmState(w, isStart = true)
        w.startState.addEdge(nt, RsmState(w, isFinal = true))
        return w.startState
    }

    /** S -> A b | c, A -> a; only c succeeds on this input. */
    private fun deadReturn(): RsmState {
        val a = Nonterminal("A")
        a.startState = RsmState(a, isStart = true)
        a.startState.addEdge(Term("a"), RsmState(a, isFinal = true))
        val s = Nonterminal("S")
        s.startState = RsmState(s, isStart = true)
        val close = RsmState(s)
        val end = RsmState(s, isFinal = true)
        s.startState.addEdge(a, close)
        close.addEdge(Term("b"), end)
        s.startState.addEdge(Term("c"), end)
        return wrap(s)
    }

    private fun origins(roots: Set<org.ucfs.sppf.node.RangeSppfNode<Int>>): Set<Triple<Int, String, Int>> {
        val visited = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<org.ucfs.sppf.node.RangeSppfNode<Int>, Boolean>())
        val pending = ArrayDeque(roots)
        val result = mutableSetOf<Triple<Int, String, Int>>()
        while (pending.isNotEmpty()) {
            val node = pending.removeLast()
            if (!visited.add(node)) continue
            val type = node.type
            if (type is org.ucfs.sppf.node.TerminalType<*>) {
                result.add(Triple(node.inputFrom, type.terminal.toString(), node.inputTo))
            }
            node.children.forEach(pending::addLast)
        }
        return result
    }

    @Test
    fun nullableRecursiveRootsAndFullForestMatchAnIndependentOracle() {
        val nt = Nonterminal("Balanced")
        nt.startState = RsmState(nt, isStart = true, isFinal = true)
        val inside = RsmState(nt)
        val close = RsmState(nt)
        nt.startState.addEdge(Term("a"), inside)
        inside.addEdge(nt, close)
        close.addEdge(Term("b"), RsmState(nt, isFinal = true))
        val start = wrap(nt)
        val rnd = kotlin.random.Random(73)
        val key = "ucfs.gll.return-lookahead"
        val previous = System.getProperty(key)
        try {
            repeat(20) { case ->
                val input = InputGraph<Int, TerminalInputLabel>()
                (0..3).forEach(input::addStartVertex)
                val edges = mutableSetOf<Triple<Int, String, Int>>()
                repeat(12) { edges.add(Triple(rnd.nextInt(4), if (rnd.nextBoolean()) "a" else "b", rnd.nextInt(4))) }
                edges.forEach { (from, term, to) -> input.addEdge(from, TerminalInputLabel(Term(term)), to) }
                val relation = (0..3).associate { (it to it) to mutableSetOf<Triple<Int, String, Int>>() }.toMutableMap()
                var changed: Boolean
                do {
                    changed = false
                    val old = relation.mapValues { it.value.toSet() }
                    for (a in edges.filter { it.second == "a" }) for (b in edges.filter { it.second == "b" }) {
                        val inner = old[a.third to b.first] ?: continue
                        val keyPair = a.first to b.third
                        if (keyPair !in relation) { relation[keyPair] = mutableSetOf(); changed = true }
                        if (relation.getValue(keyPair).addAll(inner + a + b)) changed = true
                    }
                } while (changed)
                for (enabled in listOf(false, true)) for (reach in listOf(false, true)) {
                    System.setProperty(key, enabled.toString())
                    val roots = Gll.gll(start, input, reach).parse()
                    assertEquals(relation.keys, roots.map { it.inputFrom to it.inputTo }.toSet(), "case=$case lookahead=$enabled reach=$reach")
                    if (!reach) assertEquals(relation.values.flatten().toSet(), origins(roots), "all origins case=$case lookahead=$enabled")
                }
            }
        } finally {
            if (previous == null) System.clearProperty(key) else System.setProperty(key, previous)
        }
    }

    @Test
    fun nullableNonterminalContinuationMustNotBePruned() {
        val a=Nonterminal("A");a.startState=RsmState(a,isStart=true)
        a.startState.addEdge(Term("a"),RsmState(a,isFinal=true))
        val b=Nonterminal("B");b.startState=RsmState(b,isStart=true,isFinal=true)
        val s=Nonterminal("S");s.startState=RsmState(s,isStart=true)
        val mid=RsmState(s);s.startState.addEdge(a,mid);mid.addEdge(b,RsmState(s,isFinal=true))
        val input=InputGraph<Int,TerminalInputLabel>().apply{addStartVertex(0);addEdge(0,TerminalInputLabel(Term("a")),1)}
        val key="ucfs.gll.return-lookahead";val previous=System.getProperty(key)
        try {
            System.setProperty(key,"true")
            for(reach in listOf(false,true))assertEquals(setOf(0 to 1),Gll.gll(wrap(s),input,reach).parse().map{it.inputFrom to it.inputTo}.toSet())
        }finally{if(previous==null)System.clearProperty(key)else System.setProperty(key,previous)}
    }

    @Test
    fun pastPopsDoNotMaterializeAnImpossibleReturnSlot() = withoutReturnTerminalStep {
        val a=Nonterminal("A");a.startState=RsmState(a,isStart=true,isFinal=true)
        a.startState.addEdge(Term("a"),RsmState(a,isFinal=true))
        val x=Nonterminal("X");x.startState=RsmState(x,isStart=true)
        val dead=RsmState(x);x.startState.addEdge(a,dead);dead.addEdge(Term("b"),RsmState(x,isFinal=true))
        val y=Nonterminal("Y");y.startState=RsmState(y,isStart=true)
        val live=RsmState(y);y.startState.addEdge(a,live);live.addEdge(Term("c"),RsmState(y,isFinal=true))
        val s=Nonterminal("S");s.startState=RsmState(s,isStart=true);val end=RsmState(s,isFinal=true)
        s.startState.addEdge(x,end);s.startState.addEdge(y,end)
        val start=wrap(s)
        val input=InputGraph<Int,TerminalInputLabel>().apply{addStartVertex(0);addEdge(0,TerminalInputLabel(Term("a")),1);addEdge(1,TerminalInputLabel(Term("c")),2)}
        val key="ucfs.gll.return-lookahead";val previous=System.getProperty(key)
        try {
            for(reach in listOf(false,true))for(enabled in listOf(false,true)) {
                System.setProperty(key,enabled.toString())
                val parser=Gll.gll(start,input,reach)
                assertEquals(setOf(0 to 2),parser.parse().map{it.inputFrom to it.inputTo}.toSet())
                val deadKeys=handledDescriptorsForProbe(parser.ctx.descriptors).count{it.rsmState==dead}
                if(enabled)assertEquals(0,deadKeys,"past-pop replay retained a dead return")
                else assertTrue(deadKeys>0,"nontrivial baseline")
            }
        }finally{if(previous==null)System.clearProperty(key)else System.setProperty(key,previous)}
    }

    @Test
    fun skipsMaterializingDeadNonterminalReturnsInBothStorageModes() = withoutReturnTerminalStep {
        val input = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0)
            addEdge(0, TerminalInputLabel(Term("a")), 1)
            addEdge(0, TerminalInputLabel(Term("c")), 2)
        }
        val start = deadReturn()
        val key = "ucfs.gll.return-lookahead"
        val previous = System.getProperty(key)
        try {
            for (reach in listOf(false, true)) {
                System.setProperty(key, "false")
                val baseline = Gll.gll(start, input, reach)
                val expected = baseline.parse().map { it.inputFrom to it.inputTo }.toSet()
                System.setProperty(key, "true")
                val candidate = Gll.gll(start, input, reach)
                val actual = candidate.parse().map { it.inputFrom to it.inputTo }.toSet()
                assertEquals(setOf(0 to 2), expected)
                assertEquals(expected, actual)
                assertTrue(handledDescriptorsForProbe(candidate.ctx.descriptors).size < handledDescriptorsForProbe(baseline.ctx.descriptors).size,
                    "ignored lookahead reach=$reach: baseline=${handledDescriptorsForProbe(baseline.ctx.descriptors).size} candidate=${handledDescriptorsForProbe(candidate.ctx.descriptors).size}")
            }
        } finally {
            if (previous == null) System.clearProperty(key) else System.setProperty(key, previous)
        }
    }
}
