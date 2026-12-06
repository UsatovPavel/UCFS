package parser.completion

import java.lang.management.ManagementFactory
import java.lang.ref.Reference
import org.junit.jupiter.api.Test
import org.ucfs.gss.GssNode
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.recognition.DeferredReturnGroups
import org.ucfs.parser.recognition.RecognitionCompletions
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.*

/** Observes empty/singleton losses too; no assertion that sharing always saves memory. */
class SharedCompletionHistorySparseCostTest {
    private data class Live(val cache:RecognitionCompletions<Int>,val groups:DeferredReturnGroups<Int,TerminalInputLabel>)
    private fun heap():Long {
        repeat(2) { System.gc();Thread.sleep(100) }
        return ManagementFactory.getMemoryMXBean().heapMemoryUsage.used
    }
    private fun build(owners:List<GssNode<Int>>,caller:GssNode<Int>,state:RsmState,shared:Boolean,ends:Int):Live {
        val cache=RecognitionCompletions<Int>()
        val groups=DeferredReturnGroups(InputGraph<Int,TerminalInputLabel>()) { _,_,_ -> }
        groups.oldEnds={ owner,visit ->cache.forEach(owner,visit) }
        if(shared)groups.shareHistories { cache }
        for(owner in owners) {
            if(ends==1)cache.record(owner,owner.inputPosition)
            groups.add(owner,caller,state)
        }
        return Live(cache,groups)
    }
    @Test fun manyEmptyAndSingletonRowsReportBothRepresentations() {
        val nt=Nonterminal("sparse-shared-history").also { it.startState=RsmState(it,isStart=true) }
        val caller=GssNode(nt.startState,-1)
        val target=RsmState(nt,isFinal=true)
        val state=RsmState(nt).also { it.addEdge(Term("a"),target) }
        val owners=(0 until 4096).map { GssNode(nt.startState,it) }
        val warm=ArrayList<Live>()
        for(ends in listOf(0,1))for(shared in listOf(false,true))warm.add(build(owners.take(16),caller,state,shared,ends))
        val measured=ArrayList<Live>(4)
        for(ends in listOf(0,1)) {
            val before=heap()
            val owned=build(owners,caller,state,false,ends)
            measured.add(owned)
            val ownedBytes=heap()-before
            val beforeShared=heap()
            val shared=build(owners,caller,state,true,ends)
            measured.add(shared)
            val sharedBytes=heap()-beforeShared
            val count=owners.size*ends
            for(live in listOf(owned,shared)) {
                assertEquals(count.toLong(),live.cache.endpointCount)
                assertTrue(live.groups.retentionSummary().contains("return_ends=$count;"))
            }
            assertEquals(count.toLong(),shared.cache.replayLogEntries)
            assertTrue(owned.groups.retentionSummary().contains("return_shared_nodes=0;"))
            assertTrue(shared.groups.retentionSummary().contains("return_shared_nodes=${owners.size};"))
            println("SharedHistorySparse owners=${owners.size} endsPerOwner=$ends ownedRetained=$ownedBytes sharedRetained=$sharedBytes")
            Reference.reachabilityFence(owned);Reference.reachabilityFence(shared)
        }
        Reference.reachabilityFence(measured)
        Reference.reachabilityFence(warm);Reference.reachabilityFence(owners)
    }
}
