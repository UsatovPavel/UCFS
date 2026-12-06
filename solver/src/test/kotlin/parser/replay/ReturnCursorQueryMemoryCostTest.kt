package parser.replay

import java.lang.management.ManagementFactory
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.ComponentGll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.*

/** Dedicated retained-heap control; requires G1, whose explicit old GC is checked. */
class ReturnCursorQueryMemoryCostTest {
    private val mid = 10000
    private val p = 10001
    private val q = 10002
    private val edgeBase = 20000
    private val endBase = 40000

    private fun grammar(): RsmState {
        val t1 = Nonterminal("cursor-T1")
        t1.startState = RsmState(t1, isStart = true)
        t1.startState.addEdge(Term("u"), RsmState(t1, isFinal = true))
        val t2 = Nonterminal("cursor-T2")
        t2.startState = RsmState(t2, isStart = true)
        t2.startState.addEdge(Term("v"), RsmState(t2, isFinal = true))
        val a = Nonterminal("cursor-A")
        a.startState = RsmState(a, isStart = true, isFinal = true)
        val afterT1 = RsmState(a); val callT2 = RsmState(a); val afterT2 = RsmState(a)
        a.startState.addEdge(t1, afterT1)
        afterT1.addEdge(Term("token1"), callT2)
        callT2.addEdge(t2, afterT2)
        afterT2.addEdge(Term("token2"), RsmState(a, isFinal = true))
        val s = Nonterminal("cursor-S")
        s.startState = RsmState(s, isStart = true)
        val callA = RsmState(s); val close = RsmState(s)
        s.startState.addEdge(Term("open"), callA)
        callA.addEdge(a, close)
        close.addEdge(Term("close"), RsmState(s, isFinal = true))
        val root = Nonterminal("cursor-root")
        root.startState = RsmState(root, isStart = true)
        root.startState.addEdge(s, RsmState(root, isFinal = true))
        return root.startState
    }

    private fun input(groups: Int, ends: Int) = InputGraph<Int, TerminalInputLabel>().apply {
        fun edge(from: Int, label: String, to: Int) = addEdge(from, TerminalInputLabel(Term(label)), to)
        repeat(groups) { addStartVertex(it); edge(it, "open", mid); edge(mid, "never", it) }
        edge(mid, "close", mid)
        edge(mid, "u", p); edge(p, "token1", q)
        repeat(ends) { i ->
            edge(q, "v", edgeBase + i)
            edge(edgeBase + i, "token2", endBase + i)
            edge(endBase + i, "close", endBase + i)
            edge(endBase + i, "never", mid)
        }
    }

    private fun heap(): Long {
        val old = ManagementFactory.getGarbageCollectorMXBeans().first { it.name.contains("Old") }
        val count = old.collectionCount
        repeat(2) { System.gc(); Thread.sleep(100) }
        check(old.collectionCount >= count + 2) { "explicit full GC not observed; not a valid memory cost measurement" }
        return ManagementFactory.getMemoryMXBean().heapMemoryUsage.used
    }

    private fun warm() { ComponentGll.forEachPair(grammar(), input(2, 16)) { _, _ -> } }

    @Test fun delayedNewEndsDoNotRequireAnEndpointSetForEveryWaitingReturnGroup() {
        assumeTrue(ManagementFactory.getGarbageCollectorMXBeans().any { it.name == "G1 Old Generation" },
            "retained-heap cost control requires G1; dedicated gate must execute it")
        val flags = listOf("ucfs.reach.compact", "ucfs.reach.endpoint-pops", "ucfs.gll.return-lookahead",
            "ucfs.gll.return-terminal-step", "ucfs.gll.grouped-returns", "ucfs.reach.factor-final-keys",
            "ucfs.reach.factor-empty-keys", "ucfs.gll.accepted-columns", "ucfs.gll.return-log-cursors")
        val previous = flags.associateWith { System.getProperty(it) }
        try {
            flags.forEach { System.setProperty(it, "true") }
            warm()
            val groups = 64; val ends = 8192
            val graph = input(groups, ends); val rsm = grammar()
            val pairs = BooleanArray(groups * (ends + 1))
            val before = heap()
            var extraAtFirstLateRoot: Long? = null
            var count = 0
            val summary = ReturnCursorTestProgress.expect(true) { ComponentGll.forEachPair(rsm, graph) { from, to ->
                assertTrue(from in 0 until groups)
                val target = if (to == mid) 0 else {
                    assertTrue(to in endBase until endBase + ends)
                    to - endBase + 1
                }
                val key = from * (ends + 1) + target
                assertFalse(pairs[key], "duplicate $from,$to")
                pairs[key] = true; count++
                if (to >= endBase && extraAtFirstLateRoot == null) extraAtFirstLateRoot = heap() - before
            } }
            assertEquals(524352, count)
            assertTrue(pairs.all { it })
            assertEquals(1L, summary.retiredComponents)
            assertEquals(0, summary.retainedRootRanges)
            val extra = assertNotNull(extraAtFirstLateRoot)
            println("return-cursor live at first late root: groups=$groups ends=$ends extra=$extra budget=${8L*1024*1024}; runtime=${System.getProperty("java.runtime.version")}; $summary")
            assertTrue(extra < 8L * 1024 * 1024, "per-group copied end notifications retain $extra bytes")
        } finally {
            previous.forEach { (key, value) -> if (value == null) System.clearProperty(key) else System.setProperty(key, value) }
        }
    }
}
