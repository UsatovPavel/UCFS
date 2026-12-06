package parser.completion

import java.lang.management.ManagementFactory
import java.lang.ref.Reference
import org.junit.jupiter.api.Test
import org.ucfs.descriptors.Descriptor
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.*

/** Old public factory/handler path: a return group must not copy an already owned history. */
class SharedCompletionHistoryCostTest {
    private fun heap():Long {
        repeat(2) { System.gc();Thread.sleep(100) }
        return ManagementFactory.getMemoryMXBean().heapMemoryUsage.used
    }
    @Test fun groupedReturnUsesExistingMillionEndHistoryWithoutASecondEntrySet() {
        val flags=mapOf("ucfs.reach.compact" to "true","ucfs.reach.endpoint-pops" to "true",
            "ucfs.gll.prefix-scc" to "false","ucfs.gll.grouped-returns" to "true",
            "ucfs.gll.return-terminal-step" to "true","ucfs.gll.return-lookahead" to "false",
            "ucfs.gll.share-completion-ends" to "true")
        val previous=flags.keys.associateWith { System.getProperty(it) }
        try {
            flags.forEach { (k,v)->System.setProperty(k,v) }
            val count=1_048_576
            val a=Nonterminal("shared-A");a.startState=RsmState(a,isStart=true,isFinal=true)
            val top=Nonterminal("shared-top");top.startState=RsmState(top,isStart=true)
            val call=RsmState(top);val returning=RsmState(top);val accepted=RsmState(top,isFinal=true)
            top.startState.addEdge(Term("trigger"),call)
            call.addEdge(a,returning);returning.addEdge(Term("close"),accepted)
            val root=Nonterminal("shared-root");root.startState=RsmState(root,isStart=true)
            root.startState.addEdge(top,RsmState(root,isFinal=true))
            val graph=InputGraph<Int,TerminalInputLabel>().apply {
                addStartVertex(0)
                addEdge(0,TerminalInputLabel(Term("close")),10)
                addEdge(count,TerminalInputLabel(Term("close")),20)
            }
            val parser=Gll.gll(root.startState,graph,true)
            assertTrue(parser.parse().isEmpty(),"no trigger edge exists")
            val cache=assertNotNull(parser.ctx.recognitionCompletions)
            val groups=assertNotNull(parser.ctx.deferredReturns)
            val caller=parser.ctx.gss.nodes.values.single { it.rsm===top.startState && it.inputPosition==0 }
            val child=parser.ctx.gss.getOrCreateNode(0,a.startState)
            repeat(count) { assertTrue(cache.record(child,it)) }
            assertEquals(count.toLong(),cache.endpointCount)
            val incoming=Descriptor(0,caller,call,parser.ctx.recognitionEmpty)
            val before=heap()
            parser.handleNonterminalEdge(incoming,returning,a)
            val retained=heap()-before
            assertTrue(groups.retentionSummary().contains("return_ends=$count;"))
            assertTrue(groups.flushOne())
            val first=assertNotNull(parser.ctx.descriptors.nextToHandle())
            assertSame(caller,first.gssNode);assertSame(accepted,first.rsmState);assertEquals(10,first.inputPosition)
            val activation=assertNotNull(parser.ctx.descriptors.nextToHandle())
            assertSame(child,activation.gssNode);assertSame(a.startState,activation.rsmState)
            assertNull(parser.ctx.descriptors.nextToHandle());assertFalse(groups.flushOne())
            val late=Descriptor(count,child,a.startState,parser.ctx.recognitionEmpty)
            parser.ctx.descriptors.addToHandled(late)
            parser.handleDescriptor(late)
            assertTrue(groups.flushOne())
            val second=assertNotNull(parser.ctx.descriptors.nextToHandle())
            assertSame(caller,second.gssNode);assertSame(accepted,second.rsmState);assertEquals(20,second.inputPosition)
            assertNull(parser.ctx.descriptors.nextToHandle())
            groups.popped(child,count);assertFalse(groups.flushOne(),"duplicate notification remains suppressed")
            println("SharedCompletionHistory entries=$count duplicateRetainedBytes=$retained")
            Reference.reachabilityFence(parser)
            Reference.reachabilityFence(cache)
            Reference.reachabilityFence(groups)
            Reference.reachabilityFence(child)
            assertTrue(retained<8L*1024*1024,"return group still retains a second full endpoint-entry set")
        } finally {
            previous.forEach { (k,v)->if(v==null)System.clearProperty(k) else System.setProperty(k,v) }
        }
    }
}
