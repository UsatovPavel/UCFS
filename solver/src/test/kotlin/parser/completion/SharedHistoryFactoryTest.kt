package parser.completion

import org.junit.jupiter.api.Test
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.*

class SharedHistoryFactoryTest {
    private data class Fixture(val root:RsmState,val input:InputGraph<String,TerminalInputLabel>)
    private val edges=listOf(Triple("0","a","1"),Triple("1","(","2"),Triple("2","a","3"),
        Triple("3",")","4"),Triple("4","a","5"),Triple("2","(","2"),Triple("3",")","3"))
    private fun fixture():Fixture {
        val s=Nonterminal("factory-shared-S");s.startState=RsmState(s,isStart=true,isFinal=true)
        val call=RsmState(s);val close=RsmState(s)
        s.startState.addEdge(Term("a"),s.startState)
        s.startState.addEdge(Term("("),call)
        call.addEdge(s,close);close.addEdge(Term(")"),s.startState)
        val r=Nonterminal("factory-shared-root");r.startState=RsmState(r,isStart=true)
        r.startState.addEdge(s,RsmState(r,isFinal=true))
        val input=InputGraph<String,TerminalInputLabel>()
        input.addStartVertex("0");input.addStartVertex("2")
        for((a,label,b) in edges)input.addEdge(a,TerminalInputLabel(Term(label)),b)
        return Fixture(r.startState,input)
    }
    private fun oracle():Set<Pair<String,String>> {
        val relation=(0..5).mapTo(HashSet()) { "$it" to "$it" }
        edges.filter { it.second=="a" }.forEach { relation.add(it.first to it.third) }
        var changed:Boolean
        do {
            changed=false;val old=relation.toList()
            for((a,b) in old) for((c,d) in old)if(b==c)changed=relation.add(a to d)||changed
            for(open in edges.filter { it.second=="(" })for(close in edges.filter { it.second==")" })
                if(open.third to close.first in relation)changed=relation.add(open.first to close.third)||changed
        } while(changed)
        return relation.filterTo(HashSet()) { it.first in setOf("0","2") }
    }
    private fun mode(shared:Boolean,body:()->Unit) {
        val flags=mapOf("ucfs.reach.compact" to "true","ucfs.reach.endpoint-pops" to "true",
            "ucfs.gll.prefix-scc" to "false","ucfs.gll.grouped-returns" to "true",
            "ucfs.gll.return-terminal-step" to "true","ucfs.gll.return-lookahead" to "false",
            "ucfs.gll.share-completion-ends" to shared.toString())
        val old=flags.keys.associateWith { System.getProperty(it) }
        try { flags.forEach { (k,v)->System.setProperty(k,v) };body() }
        finally { old.forEach { (k,v)->if(v==null)System.clearProperty(k) else System.setProperty(k,v) } }
    }
    private fun borrowed(parser:Gll<String,TerminalInputLabel>):Long {
        val summary=assertNotNull(parser.ctx.deferredReturns).retentionSummary()
        return Regex("return_shared_nodes=(\\d+)").find(summary)!!.groupValues[1].toLong()
    }
    @Test fun ownedBorrowedAndFullRootsMatchIndependentDyckOracle() {
        for(shared in listOf(false,true))mode(shared) {
            val f=fixture();val parser=Gll.gll(f.root,f.input,true)
            assertEquals(oracle(),parser.parse().mapTo(HashSet()) { it.inputFrom to it.inputTo })
            if(shared) {
                assertTrue(borrowed(parser)>0)
                assertTrue(assertNotNull(parser.ctx.recognitionCompletions).replayLogEntries>0)
            } else assertEquals(0L,borrowed(parser))
            val full=Gll.gll(f.root,f.input,false)
            assertEquals(oracle(),full.parse().mapTo(HashSet()) { it.inputFrom to it.inputTo })
            assertNull(full.ctx.recognitionCompletions);assertNull(full.ctx.deferredReturns)
        }
    }
    @Test fun repeatedParseCapturesFactoryModeAndRefreshesHistories() {
        for(shared in listOf(false,true))mode(shared) {
            val f=fixture();val parser=Gll.gll(f.root,f.input,true)
            val first=parser.parse().mapTo(HashSet()) { it.inputFrom to it.inputTo }
            val oldContext=parser.ctx
            System.setProperty("ucfs.gll.share-completion-ends",(!shared).toString())
            assertEquals(first,parser.parse().mapTo(HashSet()) { it.inputFrom to it.inputTo })
            assertNotSame(oldContext,parser.ctx)
            if(shared)assertTrue(borrowed(parser)>0) else assertEquals(0L,borrowed(parser))
        }
    }
    @Test fun publicContextReplacementUsesItsOwnCapturedMode()=mode(true) {
        val f=fixture();val original=Gll.gll(f.root,f.input,true)
        assertEquals(oracle(),original.parse().mapTo(HashSet()) { it.inputFrom to it.inputTo })
        System.setProperty("ucfs.gll.share-completion-ends","false")
        val replacement=Gll.gll(f.root,f.input,true)
        original.ctx=replacement.ctx
        System.setProperty("ucfs.gll.share-completion-ends","true")
        assertEquals(oracle(),original.parse().mapTo(HashSet()) { it.inputFrom to it.inputTo })
        assertEquals(0L,borrowed(original))
        val oldContext=original.ctx
        assertEquals(oracle(),original.parse().mapTo(HashSet()) { it.inputFrom to it.inputTo })
        assertNotSame(oldContext,original.ctx);assertEquals(0L,borrowed(original))
    }
}
