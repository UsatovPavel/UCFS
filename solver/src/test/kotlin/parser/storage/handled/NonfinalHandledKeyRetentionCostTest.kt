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

/** Prepared unchanged-4824892 nonfinal old-API control; not compiled or executed. */
class NonfinalHandledKeyRetentionCostTest {
    private fun retainedHeap(): Long {
        // A completed full collection must also be confirmed in the worker GC log.
        repeat(2) { System.gc(); Thread.sleep(100) }
        return ManagementFactory.getMemoryMXBean().heapMemoryUsage.used
    }

    @Test fun oneMillionNonfinalEmptyPrefixKeysDoNotRetainOneDescriptorObjectEach() {
        val property="ucfs.reach.factor-empty-keys"
        val previous=System.getProperty(property)
        try {
            System.setProperty(property,"true")
            val nonterminal=Nonterminal("generic-storage-control")
            nonterminal.startState=RsmState(nonterminal,isStart=true)
            val controls=(0 until 16).map { RsmState(nonterminal,isFinal=false) }
            val callers=(0 until 64).map { GssNode(nonterminal.startState,it) }
            val empty=getEmptyRange<Int>()
            // Warm all participating key classes and hash/queue paths first.
            val warm=DescriptorsStorage<Int>(compact=true)
            repeat(1024) { warm.addToHandled(Descriptor(it,callers[it%64],controls[it%16],empty)) }
            repeat(1024) { warm.add(Descriptor(it,callers[it%64],controls[it%16],empty)) }
            assertNull(warm.nextToHandle())
            Reference.reachabilityFence(warm)
            val baseline=retainedHeap()
            val storage=DescriptorsStorage<Int>(compact=true)
            for(caller in callers) for(control in controls) for(end in 0 until 1024)
                storage.addToHandled(Descriptor(end,caller,control,empty))
            assertEquals(1_048_576L,storage.handledEntryCount)
            val retained=retainedHeap()-baseline
            // Still read the live storage after collection; a dead local is not a memory win.
            assertEquals(1_048_576L,storage.handledEntryCount)
            for(caller in callers) for(control in controls) for(end in 0 until 1024)
                storage.add(Descriptor(end,caller,control,empty))
            assertNull(storage.nextToHandle(),"exact old keys must remain handled")
            val unseen=Descriptor(5000,callers[0],controls[0],empty)
            storage.add(unseen)
            assertSame(unseen,storage.nextToHandle(),"an absent key must still enqueue")
            assertNull(storage.nextToHandle())
            println("NonfinalHandledKeyRetention entries=${storage.handledEntryCount} retainedHeapDelta=$retained")
            Reference.reachabilityFence(storage)
            assertTrue(retained<28L*1024*1024,
                "handled membership still retains an object for every empty-prefix descriptor")
        } finally {
            if(previous==null)System.clearProperty(property) else System.setProperty(property,previous)
        }
    }
}
