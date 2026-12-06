package parser.completion

import java.util.ConcurrentModificationException
import org.junit.jupiter.api.Test
import org.ucfs.gss.GssNode
import org.ucfs.input.*
import org.ucfs.parser.recognition.DeferredReturnGroups
import org.ucfs.parser.recognition.RecognitionCompletions
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.*
import kotlin.test.*

class SharedHistoryReentrancyTest {
    private class Sentinel:RuntimeException()
    private fun fixture(shared:Boolean,action:String):Triple<DeferredReturnGroups<Int,TerminalInputLabel>,MutableSet<Int>,Sentinel> {
        val nt=Nonterminal("reentrant-log").also { it.startState=RsmState(it,isStart=true) }
        val child=GssNode(nt.startState,0);val caller=GssNode(nt.startState,100)
        val target=RsmState(nt,isFinal=true)
        val returning=RsmState(nt).also { it.addEdge(Term("a"),target) }
        val cache=RecognitionCompletions<Int>()
        val output=HashSet<Int>();val sentinel=Sentinel()
        var entered=false
        lateinit var groups:DeferredReturnGroups<Int,TerminalInputLabel>
        val graph=object:ITerminalSetInputGraph<Int,TerminalInputLabel> by CallLoopInputGraph() {
            override fun newTerminalSetMatcher()=object:TerminalSetMatcher<Int> {
                private val terminals=HashSet<ITerminal>()
                override fun add(terminal:ITerminal)=terminals.add(terminal)
                override fun targets(from:Int):Set<Int> {
                    if(!entered && ((action=="duplicate" && from==2)||(action!="duplicate" && from==1))) {
                        entered=true
                        when(action) {
                            "new" -> { cache.record(child,3);groups.popped(child,3) }
                            "duplicate" -> groups.popped(child,2)
                            "direct" -> groups.popped(child,3)
                            "throw" -> throw sentinel
                        }
                    }
                    return setOf(from)
                }
            }
        }
        groups=DeferredReturnGroups(graph) { _,_,end ->output.add(end) }
        groups.oldEnds={ owner,visit ->cache.forEach(owner,visit) }
        if(shared)groups.shareHistories { cache }
        groups.add(child,caller,returning)
        cache.record(child,2);groups.popped(child,2)
        cache.record(child,1);groups.popped(child,1)
        return Triple(groups,output,sentinel)
    }
    @Test fun lastLookupReentrantNewPopFailsFastAndRetainsQueuedEnd() {
        for(shared in listOf(false,true)) {
            val(groups,output)=fixture(shared,"new")
            assertFailsWith<ConcurrentModificationException> { groups.flushOne() }
            assertTrue(output.isEmpty())
            assertTrue(groups.flushOne())
            assertEquals(setOf(1,2,3),output)
            assertFalse(groups.flushOne())
        }
    }
    @Test fun lastLookupDirectPopDetachesAndPreservesQueuedEnd() {
        for(shared in listOf(false,true)) {
            val(groups,output)=fixture(shared,"direct")
            assertFailsWith<ConcurrentModificationException> { groups.flushOne() }
            assertTrue(output.isEmpty())
            assertTrue(groups.flushOne());assertEquals(setOf(1,2,3),output)
            assertFalse(groups.flushOne())
        }
    }
    @Test fun reentrantDuplicateDoesNotInventMutation() {
        for(shared in listOf(false,true)) {
            val(groups,output)=fixture(shared,"duplicate")
            assertTrue(groups.flushOne());assertEquals(setOf(1,2),output)
            assertFalse(groups.flushOne())
        }
    }
    @Test fun matcherSentinelPropagatesByIdentity() {
        for(shared in listOf(false,true)) {
            val(groups,_,sentinel)=fixture(shared,"throw")
            assertSame(sentinel,assertFailsWith<Sentinel> { groups.flushOne() })
        }
    }
}
