package parser.storage.handled

import org.junit.jupiter.api.Test
import org.ucfs.descriptors.Descriptor
import org.ucfs.descriptors.DescriptorsStorage
import org.ucfs.gss.GssNode
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import org.ucfs.sppf.node.*
import kotlin.test.*
import kotlin.random.Random

/** Old public storage API controls; prepared after actual old memory-cost RED; execution pending. */
class FinalHandledStorageBoundaryTest {
    private fun mode(body:()->Unit) {
        val key="ucfs.reach.factor-final-keys";val previous=System.getProperty(key)
        try { System.setProperty(key,"true");body() }
        finally { if(previous==null)System.clearProperty(key) else System.setProperty(key,previous) }
    }
    private fun states(): Pair<RsmState,RsmState> {
        val nt=Nonterminal("storage-boundary")
        return RsmState(nt,isStart=true) to RsmState(nt,isFinal=true)
    }
    @Test fun changingLeafEligibilityDoesNotHideAnOldKeyOrDuplicateIt()=mode {
        val (entry,leaf)=states();val caller=GssNode(entry,0)
        val key=Descriptor(1,caller,leaf,getEmptyRange<Int>())
        val storage=DescriptorsStorage<Int>(compact=true)
        storage.addToHandled(key)
        assertEquals(1L,storage.factoredHandledEntryCount)
        leaf.addEdge(Term("new-outgoing"),entry)
        storage.add(key);assertNull(storage.nextToHandle())
        storage.addToHandled(key)
        assertEquals(1L,storage.handledEntryCount)
        leaf.terminalEdgesStorage.clear()
        storage.add(key);assertNull(storage.nextToHandle())
        assertEquals(1L,storage.handledEntryCount)
    }
    @Test fun anOriginallyOutgoingFinalKeyRemainsPresentAfterItsEdgesAreRemoved()=mode {
        val (entry,leaf)=states();val caller=GssNode(entry,0)
        leaf.addEdge(Term("old-outgoing"),entry)
        val key=Descriptor(1,caller,leaf,getEmptyRange<Int>())
        val storage=DescriptorsStorage<Int>(compact=true)
        storage.addToHandled(key)
        assertEquals(0L,storage.factoredHandledEntryCount)
        leaf.terminalEdgesStorage.clear()
        storage.add(key);assertNull(storage.nextToHandle())
        storage.addToHandled(key)
        assertEquals(1L,storage.handledEntryCount)
    }
    @Test fun nonemptyPrefixesAndNewEndsRemainSeparateKeys()=mode {
        val (entry,leaf)=states();val caller=GssNode(entry,0)
        val empty=getEmptyRange<Int>()
        val nonempty=RangeSppfNode(InputRange(0,1),RsmRange(entry,leaf),NonterminalType(entry))
        val storage=DescriptorsStorage<Int>(compact=true)
        storage.addToHandled(Descriptor(1,caller,leaf,empty))
        val otherPrefix=Descriptor(1,caller,leaf,nonempty)
        storage.add(otherPrefix);assertSame(otherPrefix,storage.nextToHandle())
        storage.addToHandled(otherPrefix)
        assertEquals(2L,storage.handledEntryCount)
        storage.add(Descriptor(1,GssNode(entry.copy(),0),leaf.copy(),getEmptyRange<Int>()))
        assertNull(storage.nextToHandle())
        val unseen=Descriptor(2,caller,leaf,empty)
        storage.add(unseen);assertSame(unseen,storage.nextToHandle())
        assertNull(storage.nextToHandle())
    }
    @Test fun pendingLifoAndDuplicateSuppressionMatchTheOriginalStorage()=mode {
        val (entry,leaf)=states();val caller=GssNode(entry,0)
        for(compact in listOf(false,true)) {
            val storage=DescriptorsStorage<Int>(compact)
            val first=Descriptor(1,caller,leaf,getEmptyRange<Int>())
            val last=Descriptor(2,caller,leaf,getEmptyRange<Int>())
            storage.add(first);storage.add(last);storage.add(last)
            assertSame(last,storage.nextToHandle());storage.addToHandled(last)
            assertSame(first,storage.nextToHandle());storage.addToHandled(first)
            assertNull(storage.nextToHandle());assertEquals(2L,storage.handledEntryCount)
        }
    }
    @Test fun capturedModeAndDefaultFullStorageDoNotChangeAfterPropertyUpdates()=mode {
        val property="ucfs.reach.factor-final-keys"
        val (entry,leaf)=states();val caller=GssNode(entry,0)
        val full=DescriptorsStorage<Int>(compact=false)
        val enabled=DescriptorsStorage<Int>(compact=true)
        System.setProperty(property,"false")
        val disabled=DescriptorsStorage<Int>(compact=true)
        val key=Descriptor(1,caller,leaf,getEmptyRange<Int>())
        for(storage in listOf(full,enabled,disabled)) {
            storage.addToHandled(key);storage.add(key)
            assertNull(storage.nextToHandle());assertEquals(1L,storage.handledEntryCount)
        }
        assertEquals(0L,full.factoredHandledEntryCount)
        assertEquals(1L,enabled.factoredHandledEntryCount)
        assertEquals(0L,disabled.factoredHandledEntryCount)
    }
    @Test fun directAuthorityInsertionDoesNotTrustOptionalPositiveProof()=mode {
        val (entry,leaf)=states();val caller=GssNode<Int?>(entry,null)
        val storage=DescriptorsStorage<Int?>(compact=true)
        storage.knownHandled={true}
        storage.addToHandled(Descriptor(null,caller,leaf,getEmptyRange<Int?>()))
        assertEquals(1L,storage.handledEntryCount)
        assertEquals(1L,storage.factoredHandledEntryCount)
        storage.knownHandled=null
        storage.add(Descriptor(null,GssNode(entry.copy(),null),leaf.copy(),getEmptyRange<Int?>()))
        assertNull(storage.nextToHandle())
        val unknown=Descriptor(7,caller,leaf,getEmptyRange<Int?>())
        storage.add(unknown);assertSame(unknown,storage.nextToHandle())
    }
    @Test fun mixedStoresMatchReferenceWithNullableKeysAliasesAndEdgeMutation()=mode {
        val (entry,leaf)=states()
        val controls=(0 until 7).map { leaf.copy(numId=leaf.numId+it) }
        val callers=(0 until 11).map { GssNode<Int?>(entry,it) }
        val empty=getEmptyRange<Int?>()
        val prefix=RangeSppfNode(InputRange<Int?>(0,1),RsmRange(entry,leaf),NonterminalType(entry))
        val reference=HashSet<Descriptor<Int?>>()
        val storage=DescriptorsStorage<Int?>(compact=true)
        val random=Random(174)
        repeat(5000) { step ->
            val state=controls[random.nextInt(controls.size)]
            if(step%19==0) {
                if(state.terminalEdgesStorage.isEmpty()) state.addEdge(Term("mutable"),entry)
                else state.terminalEdgesStorage.clear()
            }
            val owner=callers[random.nextInt(callers.size)].let { if(step%3==0)it.copy() else it }
            val end=if(step%7==0)null else random.nextInt(23)
            val key=Descriptor(end,owner,state,if(step%5==0)prefix else empty)
            if(random.nextBoolean()) {
                reference.add(key);storage.addToHandled(key)
            } else {
                storage.add(key)
                if(key in reference) assertNull(storage.nextToHandle())
                else assertSame(key,storage.nextToHandle())
                assertNull(storage.nextToHandle())
            }
            assertEquals(reference.size.toLong(),storage.handledEntryCount)
        }
        for(key in reference) { storage.add(key);assertNull(storage.nextToHandle()) }
        assertTrue(storage.factoredHandledEntryCount>0)
        assertTrue(storage.factoredHandledEntryCount<storage.handledEntryCount)
        assertTrue(storage.factoredHandledRowCount>0)
    }

    @Test fun outgoingNonterminalIsNotLeafAndRouteChangeDoesNotDoubleCount()=mode {
        val (entry,leaf)=states();val caller=GssNode(entry,0)
        leaf.addEdge(entry.nonterminal,entry)
        val storage=DescriptorsStorage<Int>(compact=true)
        val old=Descriptor(1,caller,leaf,getEmptyRange<Int>())
        storage.addToHandled(old)
        assertEquals(1L,storage.handledEntryCount)
        assertEquals(0L,storage.factoredHandledEntryCount)
        leaf.nonterminalEdgesStorage.clear()
        storage.addToHandled(old);storage.add(old)
        assertNull(storage.nextToHandle())
        assertEquals(1L,storage.handledEntryCount)
        assertEquals(0L,storage.factoredHandledEntryCount)
        storage.addToHandled(Descriptor(2,caller,leaf,getEmptyRange<Int>()))
        assertEquals(2L,storage.handledEntryCount)
        assertEquals(1L,storage.factoredHandledEntryCount)
    }

}
