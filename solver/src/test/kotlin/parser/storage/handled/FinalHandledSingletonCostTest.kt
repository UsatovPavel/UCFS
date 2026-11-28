package parser.storage.handled

import java.lang.management.ManagementFactory
import java.lang.ref.Reference
import org.junit.jupiter.api.Test
import org.ucfs.descriptors.Descriptor
import org.ucfs.descriptors.DescriptorsStorage
import org.ucfs.gss.GssNode
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.sppf.node.getEmptyRange
import kotlin.test.*

/** Records a potential negative: singleton rows can cost more than complete descriptor keys. */
class FinalHandledSingletonCostTest {
    private fun retainedHeap():Long {
        repeat(2) { System.gc();Thread.sleep(100) }
        return ManagementFactory.getMemoryMXBean().heapMemoryUsage.used
    }
    @Test fun singletonOwnersReportBothRepresentationsWithoutAssumingSavings() {
        val property="ucfs.reach.factor-final-keys"
        val previous=System.getProperty(property)
        try {
            val nt=Nonterminal("singleton-storage-control")
            val entry=RsmState(nt,isStart=true)
            val leaf=RsmState(nt,isFinal=true)
            val owners=(0 until 50_000).map { GssNode(entry,it) }
            val empty=getEmptyRange<Int>()
            System.setProperty(property,"false")
            val warm=DescriptorsStorage<Int>(compact=true)
            repeat(1024) { warm.addToHandled(Descriptor(it,owners[it],leaf,empty)) }
            System.setProperty(property,"true")
            val warmCandidate=DescriptorsStorage<Int>(compact=true)
            repeat(1024) { warmCandidate.addToHandled(Descriptor(it,owners[it],leaf,empty)) }
            System.setProperty(property,"false")
            val before=retainedHeap()
            val original=DescriptorsStorage<Int>(compact=true)
            for(owner in owners)original.addToHandled(Descriptor(owner.inputPosition,owner,leaf,empty))
            val originalBytes=retainedHeap()-before
            assertEquals(50_000L,original.handledEntryCount)
            assertEquals(0L,original.factoredHandledEntryCount)
            System.setProperty(property,"true")
            val beforeCandidate=retainedHeap()
            val candidate=DescriptorsStorage<Int>(compact=true)
            for(owner in owners)candidate.addToHandled(Descriptor(owner.inputPosition,owner,leaf,empty))
            val candidateBytes=retainedHeap()-beforeCandidate
            assertEquals(50_000L,candidate.handledEntryCount)
            assertEquals(50_000L,candidate.factoredHandledEntryCount)
            assertEquals(50_000L,candidate.factoredHandledRowCount)
            for(owner in owners) {
                candidate.add(Descriptor(owner.inputPosition,owner,leaf,empty))
                assertNull(candidate.nextToHandle())
            }
            println("FinalHandledSingleton entries=50000 originalRetained=$originalBytes candidateRetained=$candidateBytes")
            // These references must remain live through both measurements.
            Reference.reachabilityFence(original)
            Reference.reachabilityFence(candidate)
            Reference.reachabilityFence(warm)
            Reference.reachabilityFence(warmCandidate)
            Reference.reachabilityFence(owners)
        } finally {
            if(previous==null)System.clearProperty(property) else System.setProperty(property,previous)
        }
    }
}
