package parser.probes

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.lang.management.ManagementFactory
import java.lang.ref.Reference
import java.security.MessageDigest
import kotlin.test.assertEquals

/** Diagnostic probe: invoke only with UCFS_NO_INTERN_PROBE_MODE=on|off. */
class ReachNoInternHeapProbeTest {
    @Test
    fun measureRetainedReachabilityParser() {
        val mode = System.getenv("UCFS_NO_INTERN_PROBE_MODE")
        assumeTrue(mode == "on" || mode == "off")
        val dense = System.getenv("UCFS_NO_INTERN_PROBE_CASE") == "dense"
        System.setProperty("ucfs.reach.intern", if (mode == "on") "true" else "false")

        val a = Term("a")
        val b = Term("b")
        val p = Nonterminal("P")
        val p0 = RsmState(p, isStart = true)
        val p1 = RsmState(p)
        val p2 = RsmState(p)
        val pFinal = RsmState(p, isFinal = true)
        p.startState = p0
        p0.addEdge(a, p1)
        p1.addEdge(p, pFinal)
        p0.addEdge(p, p2)
        p2.addEdge(p, pFinal)
        p0.addEdge(b, pFinal)
        val fictive = Nonterminal("fictive")
        val start = RsmState(fictive, isStart = true)
        val final = RsmState(fictive, isFinal = true)
        fictive.startState = start
        start.addEdge(p, final)

        val chainLength = if (dense) 200 else 400
        val graph = InputGraph<Int, TerminalInputLabel>()
        for (v in 0..chainLength + 1) graph.addStartVertex(v)
        for (v in 0 until chainLength) {
            graph.addEdge(v, TerminalInputLabel(a), v + 1)
            if (dense) graph.addEdge(v, TerminalInputLabel(b), v + 1)
        }
        if (!dense) graph.addEdge(chainLength, TerminalInputLabel(b), chainLength + 1)

        val parser = Gll.gll(start, graph, reachabilityOnly = true)
        fun usedHeap(): Long {
            System.gc()
            System.gc()
            return ManagementFactory.getMemoryMXBean().heapMemoryUsage.used
        }
        val before = usedHeap()
        val result = parser.parse()
        val after = usedHeap()
        val pairs = result.map { it.inputRange!!.from to it.inputRange!!.to }.sortedWith(compareBy({ it.first }, { it.second }))
        if (dense) assertEquals(chainLength * (chainLength + 1) / 2, pairs.size)
        else assertEquals(chainLength + 1, pairs.size)
        val digest = MessageDigest.getInstance("SHA-256")
        for ((from, to) in pairs) {
            digest.update("$from:$to\n".toByteArray())
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        val collectors = ManagementFactory.getGarbageCollectorMXBeans().joinToString(",") { it.name }
        println("ReachNoInternHeap mode=$mode case=${if (dense) "dense" else "chain"} chain=$chainLength pairs=${pairs.size} " +
                "answerSha=$sha gssNodes=${parser.ctx.gss.nodes.size} retainedDelta=${after - before} " +
                "collectors=$collectors")
        Reference.reachabilityFence(parser)
        Reference.reachabilityFence(result)
    }
}
