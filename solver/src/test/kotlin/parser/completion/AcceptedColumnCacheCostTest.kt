package parser.completion

import org.junit.jupiter.api.Test
import org.ucfs.gss.GssNode
import org.ucfs.parser.recognition.RecognitionCompletions
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import kotlin.test.*

/** Old API cost characterization; no elapsed-time assertion or guessed macro speedup. */
class AcceptedColumnCacheCostTest {
    private class Value(val id:Int) {
        override fun hashCode():Int { hashCalls++; return id }
        override fun equals(other:Any?):Boolean=other is Value && id==other.id
        companion object { var hashCalls=0L }
    }
    @Test fun repeatedAcceptedEndpointDoesNotReprobeEveryPhysicalHistory() {
        val property="ucfs.gll.accepted-columns"
        val previous=System.getProperty(property)
        try {
            System.setProperty(property,"true")
            val nt=Nonterminal("column-cost")
            nt.startState=RsmState(nt,isStart=true)
            val accepted=RsmState(nt,isFinal=true)
            val other=RsmState(nt,isFinal=true)
            val nodes=(0 until 256).map { GssNode(nt.startState,Value(it)) }
            val cache=RecognitionCompletions<Value>()
            val stored=Value(1_000_000)
            val query=Value(1_000_000)
            for(node in nodes)assertTrue(cache.recordAccepted(node,stored,accepted))
            Value.hashCalls=0
            repeat(64) { for(node in nodes)assertTrue(cache.wasAcceptedAt(node,accepted,query)) }
            val probes=Value.hashCalls
            // Check literal false cases before the work bound. No cache may invent a proof.
            for(node in nodes) {
                assertFalse(cache.wasAcceptedAt(node,other,query))
                assertFalse(cache.wasAcceptedAt(node,accepted,Value(-99)))
            }
            val foreign=GssNode(nt.startState,Value(0))
            assertEquals(nodes.first(),foreign)
            assertFalse(cache.wasAcceptedAt(foreign,accepted,query),"physical histories remain independent")
            println("AcceptedColumnCost requests=16384 endpointHashCalls=$probes")
            assertTrue(probes<4096,"repeated accepted endpoint lookups still probe each physical history")
        } finally {
            if(previous==null)System.clearProperty(property) else System.setProperty(property,previous)
        }
    }

    private fun retainedHeap():Long {
        repeat(2) { System.gc(); Thread.sleep(100) }
        return java.lang.management.ManagementFactory.getMemoryMXBean().heapMemoryUsage.used
    }
    @Test fun coldEndpointCacheStaysBounded() {
        val property="ucfs.gll.accepted-columns"
        val previous=System.getProperty(property)
        try {
            System.setProperty(property,"true")
            val nt=Nonterminal("column-memory")
            nt.startState=RsmState(nt,isStart=true)
            val leaf=RsmState(nt,isFinal=true)
            val node=GssNode(nt.startState,Value(-1))
            val warm=RecognitionCompletions<Value>()
            val known=Value(-2)
            assertTrue(warm.recordAccepted(node,known,leaf))
            repeat(16) { assertTrue(warm.wasAcceptedAt(node,leaf,known)) }
            retainedHeap()
            val cache=RecognitionCompletions<Value>()
            assertTrue(cache.recordAccepted(node,known,leaf))
            val queries=(0 until 8192).map { Value(it+2000) }
            val before=retainedHeap()
            for(query in queries)assertFalse(cache.wasAcceptedAt(node,leaf,query))
            val retained=retainedHeap()-before
            assertTrue(cache.wasAcceptedAt(node,leaf,known))
            java.lang.ref.Reference.reachabilityFence(cache)
            java.lang.ref.Reference.reachabilityFence(warm)
            java.lang.ref.Reference.reachabilityFence(queries)
            println("AcceptedColumnMemory coldKeys=8192 extraRetainedBytes=$retained")
            assertTrue(retained<2L*1024*1024,"cold accepted-column cache exceeded predeclared2MiB retained bound")
        } finally {
            if(previous==null)System.clearProperty(property) else System.setProperty(property,previous)
        }
    }

}
