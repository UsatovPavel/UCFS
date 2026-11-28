package parser.completion

import org.junit.jupiter.api.Test
import org.ucfs.gss.GssNode
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.recognition.DeferredReturnGroups
import org.ucfs.parser.recognition.RecognitionCompletions
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import org.ucfs.sppf.node.*
import kotlin.test.*

class SharedCompletionHistoryTest {
    private class Fixture(shared:Boolean, val cache:RecognitionCompletions<Int> = RecognitionCompletions()) {
        val nt=Nonterminal("history-view").also { it.startState=RsmState(it,isStart=true) }
        val child=GssNode(nt.startState,0)
        val caller=GssNode(nt.startState,100)
        val target=RsmState(nt,isFinal=true)
        val input=InputGraph<Int,TerminalInputLabel>()
        val output=LinkedHashSet<Int>()
        val groups=DeferredReturnGroups(input) { owner,state,end ->
            assertSame(caller,owner);assertSame(target,state);output.add(end)
        }.also {
            it.oldEnds={ owner,visit -> cache.forEach(owner,visit) }
            if(shared)it.shareHistories { cache }
        }
        fun edge(from:Int,label:String,to:Int) { input.addEdge(from,TerminalInputLabel(Term(label)),to) }
        fun add(label:String, owner:GssNode<Int> =child) {
            val state=RsmState(nt).also { it.addEdge(Term(label),target) }
            groups.add(owner,caller,state)
        }
        fun flush():Set<Int> {
            output.clear();while(groups.flushOne()) { }
            return output.toSet()
        }
    }
    @Test fun lateTerminalsAndNewEndsMatchOwnedHistory() {
        for(shared in listOf(false,true)) {
            val f=Fixture(shared)
            f.edge(1,"a",11);f.edge(2,"a",22);f.edge(1,"b",12);f.edge(2,"b",23)
            f.cache.record(f.child,1);f.add("a")
            assertEquals(setOf(11),f.flush())
            f.cache.record(f.child,2);f.groups.popped(f.child,2)
            assertEquals(setOf(22),f.flush())
            f.add("b");assertEquals(setOf(11,12,22,23),f.flush())
            f.groups.popped(f.child,2);assertEquals(emptySet(),f.flush())
            if(shared) {
                assertTrue(f.groups.retentionSummary().contains("return_shared_nodes=1;"))
                assertTrue(f.groups.retentionSummary().contains("return_owned_end_entries=0;"))
            }
        }
    }
    @Test fun unnotifiedSourceGrowthDoesNotWidenTheRegisteredSnapshot() {
        for(shared in listOf(false,true)) {
            val f=Fixture(shared)
            f.edge(1,"a",11);f.edge(2,"b",22);f.edge(3,"b",33);f.edge(2,"c",222)
            f.cache.record(f.child,1);f.add("a");assertEquals(setOf(11),f.flush())
            f.cache.record(f.child,2)
            f.add("b");assertEquals(setOf(11),f.flush(),"unnotified2 must stay absent")
            f.cache.record(f.child,3);f.groups.popped(f.child,3)
            assertEquals(setOf(33),f.flush())
            f.add("c");assertEquals(setOf(11,33),f.flush())
            f.groups.popped(f.child,2);assertEquals(setOf(22,222),f.flush())
            if(shared)assertTrue(f.groups.retentionSummary().contains("return_shared_nodes=0;"))
        }
    }
    @Test fun equalForeignPhysicalOwnerDetachesWithoutImportingItsOtherEnds() {
        for(shared in listOf(false,true)) {
            val f=Fixture(shared);val alias=GssNode(f.nt.startState.copy(),0)
            assertEquals(f.child,alias);assertNotSame(f.child,alias)
            f.edge(1,"a",11);f.edge(2,"b",22);f.edge(3,"a",33)
            f.cache.record(f.child,1);f.cache.record(alias,2)
            f.add("a");assertEquals(setOf(11),f.flush())
            f.add("b",alias);assertEquals(setOf(11),f.flush(),"late alias registration imports no old alias2")
            f.cache.record(alias,3);f.groups.popped(alias,3);assertEquals(setOf(33),f.flush())
            f.groups.popped(alias,2);assertEquals(setOf(22),f.flush())
            if(shared)assertTrue(f.groups.retentionSummary().contains("return_shared_nodes=0;"))
        }
    }
    @Test fun unrecordedDirectEventsAndNonLastDuplicatesKeepLegacyBehavior() {
        for(shared in listOf(false,true)) {
            val f=Fixture(shared);f.edge(1,"a",11);f.edge(2,"a",22);f.edge(7,"a",77)
            f.cache.record(f.child,1);f.cache.record(f.child,2);f.add("a")
            assertEquals(setOf(11,22),f.flush())
            f.groups.popped(f.child,1);assertEquals(emptySet(),f.flush())
            f.groups.popped(f.child,7);assertEquals(setOf(77),f.flush())
            assertTrue(f.groups.retentionSummary().contains("return_ends=3;"))
        }
    }
    @Test fun providerOverrideRestoresLegacySnapshotForFutureNodes() {
        val f=Fixture(true);f.edge(9,"a",99)
        f.cache.record(f.child,1)
        f.groups.oldEnds={ _,visit -> visit(9) }
        f.add("a");assertEquals(setOf(99),f.flush())
        assertTrue(f.groups.retentionSummary().contains("return_shared_nodes=0;"))
        assertEquals(0L,f.cache.replayLogEntries)
    }
    @Test fun disabledAcceptanceCacheStillHasAnExactReplayLog() {
        val f=Fixture(true,RecognitionCompletions(maxCachedExceptions=0,maxRowExceptions=0))
        f.edge(1,"a",11);f.edge(2,"a",22)
        f.cache.record(f.child,1);f.add("a");assertEquals(setOf(11),f.flush())
        f.cache.recordAccepted(f.child,2,f.target)
        assertEquals(1L,f.cache.disabledCacheRows)
        f.groups.popped(f.child,2);assertEquals(setOf(22),f.flush())
        assertTrue(f.groups.retentionSummary().contains("return_shared_nodes=1;"))
    }
    private class Collision(val n:Int) {
        override fun hashCode()=0
        override fun equals(other:Any?)=other is Collision && n==other.n
    }
    @Test fun nullableAndCollidingGenericEndsStayExact() {
        val nt=Nonterminal("nullable-log").also { it.startState=RsmState(it,isStart=true) }
        val child=GssNode<Collision?>(nt.startState,null)
        val caller=GssNode<Collision?>(nt.startState,Collision(-1))
        val target=RsmState(nt,isFinal=true)
        val state=RsmState(nt).also { it.addEdge(Term("a"),target) }
        val cache=RecognitionCompletions<Collision?>()
        val input=InputGraph<Collision?,TerminalInputLabel>().apply {
            addEdge(null,TerminalInputLabel(Term("a")),Collision(10))
            addEdge(Collision(1),TerminalInputLabel(Term("a")),null)
        }
        val output=HashSet<Collision?>()
        val groups=DeferredReturnGroups(input) { _,_,end ->output.add(end) }
        groups.oldEnds={ owner,visit ->cache.forEach(owner,visit) };groups.shareHistories { cache }
        cache.record(child,null);groups.add(child,caller,state);assertTrue(groups.flushOne())
        assertEquals(setOf<Collision?>(Collision(10)),output)
        output.clear();cache.record(child,Collision(1));groups.popped(child,Collision(1))
        assertTrue(groups.flushOne());assertEquals(setOf<Collision?>(null),output)
        assertTrue(groups.retentionSummary().contains("return_shared_nodes=1;"))
    }
    @Test fun absentSourceAndLateConfigurationHaveConservativeBehavior() {
        val f=Fixture(false)
        f.groups.shareHistories { null }
        f.child.popped.add(RangeSppfNode(InputRange(0,1),RsmRange(f.nt.startState,f.target),NonterminalType(f.nt.startState)))
        f.edge(1,"a",11);f.add("a");assertEquals(setOf(11),f.flush())
        assertTrue(f.groups.retentionSummary().contains("return_shared_nodes=0;"))
        assertFailsWith<IllegalStateException> { f.groups.shareHistories { f.cache } }
    }
    @Test fun lastBorrowerReleasesLogAndFutureRecordsDoNotAllocateIt() {
        val f=Fixture(true)
        f.edge(1,"a",11);f.edge(2,"b",22);f.edge(3,"a",33)
        f.cache.record(f.child,1);f.add("a");assertEquals(setOf(11),f.flush())
        f.cache.record(f.child,2);f.cache.record(f.child,3)
        f.groups.popped(f.child,3);assertEquals(setOf(33),f.flush())
        f.add("b");assertEquals(setOf(11,33),f.flush())
        repeat(100) { f.cache.record(f.child,1000+it) }
        println("DetachedHistory replayLogEntries=${f.cache.replayLogEntries}")
        assertEquals(0L,f.cache.replayLogEntries,"no reader remains for this log")
    }
    @Test fun oneReaderCanDetachWhileAnotherContinuesAndLastThenReleases() {
        val f=Fixture(true);f.edge(1,"a",11);f.edge(2,"a",22);f.edge(7,"a",77);f.edge(8,"a",88)
        f.cache.record(f.child,1);f.add("a");assertEquals(setOf(11),f.flush())
        val secondOutput=HashSet<Int>()
        val second=DeferredReturnGroups(f.input) { _,_,end ->secondOutput.add(end) }
        second.oldEnds={ owner,visit ->f.cache.forEach(owner,visit) };second.shareHistories { f.cache }
        val state=RsmState(f.nt).also { it.addEdge(Term("a"),f.target) }
        second.add(f.child,f.caller,state);assertTrue(second.flushOne());assertEquals(setOf(11),secondOutput)
        f.groups.popped(f.child,7);assertEquals(setOf(77),f.flush())
        assertEquals(1L,f.cache.replayLogEntries,"the second borrower still needs this log")
        secondOutput.clear();f.cache.record(f.child,2);second.popped(f.child,2)
        assertTrue(second.flushOne());assertEquals(setOf(22),secondOutput)
        secondOutput.clear();second.popped(f.child,8)
        assertTrue(second.flushOne());assertEquals(setOf(88),secondOutput)
        assertEquals(0L,f.cache.replayLogEntries,"last borrower must release")
        f.cache.record(f.child,3);assertEquals(0L,f.cache.replayLogEntries)
    }
    @Test fun sourceIsSelectedOnceWhenItIsTemporarilyAbsent() {
        val f=Fixture(false);f.cache.record(f.child,1)
        f.child.popped.add(RangeSppfNode(InputRange(0,9),RsmRange(f.nt.startState,f.target),NonterminalType(f.nt.startState)))
        f.edge(1,"a",11);f.edge(9,"a",99)
        var calls=0
        f.groups.shareHistories { calls++;if(calls==1)null else f.cache }
        f.add("a");val result=f.flush()
        println("HistorySourceSelection calls=$calls result=$result")
        assertEquals(setOf(99),result)
        assertEquals(1,calls)
    }

}
