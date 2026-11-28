package parser.storage.descriptor

import org.junit.jupiter.api.Test
import org.ucfs.descriptors.Descriptor
import org.ucfs.descriptors.DescriptorsStorage
import org.ucfs.gss.GssNode
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import org.ucfs.sppf.node.*
import kotlin.random.Random
import kotlin.test.*

class AllEmptyKeyStorageTest {
    private fun mode(body:()->Unit) {
        val property="ucfs.reach.factor-empty-keys";val old=System.getProperty(property)
        try {System.setProperty(property,"true");body()}
        finally {if(old==null)System.clearProperty(property) else System.setProperty(property,old)}
    }
    @Test fun nonfinalAndOutgoingAcceptingStatesKeepExactKeysAndLifo()=mode {
        val nt=Nonterminal("all-key-states");val entry=RsmState(nt,isStart=true)
        val nonfinal=RsmState(nt);val final=RsmState(nt,isFinal=true)
        nonfinal.addEdge(Term("n"),final);final.addEdge(Term("x"),nonfinal)
        val node=GssNode(entry,0);val empty=getEmptyRange<Int>()
        val s=DescriptorsStorage<Int>(compact=true)
        val a=Descriptor(1,node,nonfinal,empty);val b=Descriptor(2,node,final,empty)
        s.add(a);s.add(b);s.add(b)
        assertSame(b,s.nextToHandle());s.addToHandled(b)
        assertSame(a,s.nextToHandle());s.addToHandled(a)
        assertNull(s.nextToHandle());assertEquals(2L,s.factoredHandledEntryCount)
        nonfinal.terminalEdgesStorage.clear();final.terminalEdgesStorage.clear()
        s.add(a.copy(gssNode=node.copy(),rsmState=nonfinal.copy()));assertNull(s.nextToHandle())
        s.addToHandled(a);assertEquals(2L,s.handledEntryCount)
    }
    @Test fun nonemptyPrefixAndUnknownControlStayIndependent()=mode {
        val nt=Nonterminal("all-key-prefix");val entry=RsmState(nt,isStart=true)
        val slot=RsmState(nt);val node=GssNode<Int?>(entry,null)
        val empty=getEmptyRange<Int?>()
        val nonempty=RangeSppfNode(InputRange<Int?>(null,1),RsmRange(entry,slot),NonterminalType(entry))
        val s=DescriptorsStorage<Int?>(compact=true)
        val a=Descriptor(null,node,slot,empty);s.addToHandled(a)
        val b=a.copy(sppfNode=nonempty);s.add(b);assertSame(b,s.nextToHandle());s.addToHandled(b)
        assertEquals(2L,s.handledEntryCount);assertEquals(1L,s.factoredHandledEntryCount)
        val c=a.copy(rsmState=RsmState(nt));s.add(c);assertSame(c,s.nextToHandle())
        s.add(a.copy(gssNode=node.copy(),rsmState=slot.copy()));assertNull(s.nextToHandle())
    }
    @Test fun storageCapturesModeAndFullStorageRetainsItsOriginalRoute()=mode {
        val nt=Nonterminal("all-key-mode");val entry=RsmState(nt,isStart=true);val slot=RsmState(nt)
        val enabled=DescriptorsStorage<Int>(true);val full=DescriptorsStorage<Int>(false)
        System.setProperty("ucfs.reach.factor-empty-keys","false")
        val disabled=DescriptorsStorage<Int>(true)
        val d=Descriptor(1,GssNode(entry,0),slot,getEmptyRange<Int>())
        for(s in listOf(enabled,full,disabled)) {s.addToHandled(d);s.add(d);assertNull(s.nextToHandle())}
        assertEquals(1L,enabled.factoredHandledEntryCount)
        assertEquals(0L,full.factoredHandledEntryCount);assertEquals(0L,disabled.factoredHandledEntryCount)
    }
    @Test fun mixedControlValuesNullAliasesAndEdgeChangesMatchAnIndependentSet()=mode {
        val nt=Nonterminal("all-key-model");val entry=RsmState(nt,isStart=true)
        val controls=(0..6).map { RsmState(nt,isFinal=it%2==0) }
        val owners=(0..8).map { GssNode<Int?>(entry,it) }
        val empty=getEmptyRange<Int?>()
        val other=RangeSppfNode(InputRange<Int?>(0,1),RsmRange(entry,controls[0]),NonterminalType(entry))
        val s=DescriptorsStorage<Int?>(true);val expected=HashSet<Descriptor<Int?>>()
        val random=Random(212)
        repeat(5000) {step ->
            val state=controls.random(random)
            if(step%17==0) {if(state.terminalEdgesStorage.isEmpty())state.addEdge(Term("later"),entry) else state.terminalEdgesStorage.clear()}
            val owner=owners.random(random).let {if(step%3==0)it.copy() else it}
            val end=if(step%7==0)null else random.nextInt(20)
            val d=Descriptor(end,owner,state,if(step%5==0)other else empty)
            if(random.nextBoolean()) {expected.add(d);s.addToHandled(d)}
            else {s.add(d);if(d in expected)assertNull(s.nextToHandle()) else assertSame(d,s.nextToHandle())}
            assertNull(s.nextToHandle());assertEquals(expected.size.toLong(),s.handledEntryCount)
        }
        for(d in expected){s.add(d);assertNull(s.nextToHandle())}
    }
}
