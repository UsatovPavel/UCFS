package parser.completion

import java.util.BitSet
import org.junit.jupiter.api.Test
import org.ucfs.gss.GssNode
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.BatchedGll
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.random.Random
import kotlin.test.*

class ColumnsEmptyKeysIntegrationTest {
    private fun grammar():RsmState {
        val s=Nonterminal("columns-S");s.startState=RsmState(s,isStart=true,isFinal=true)
        val call=RsmState(s);val close=RsmState(s)
        s.startState.addEdge(Term("n"),s.startState)
        s.startState.addEdge(Term("op--0"),call)
        call.addEdge(s,close);close.addEdge(Term("cp--0"),s.startState)
        val wrapper=Nonterminal("columns-root");wrapper.startState=RsmState(wrapper,isStart=true)
        wrapper.startState.addEdge(s,RsmState(wrapper,isFinal=true))
        return wrapper.startState
    }
    private fun mode(all:Boolean,columns:Boolean,body:()->Unit) {
        val values=mapOf("ucfs.reach.compact" to "true","ucfs.reach.endpoint-pops" to "true",
            "ucfs.gll.return-lookahead" to "true","ucfs.gll.return-terminal-step" to "true",
            "ucfs.gll.grouped-returns" to "true","ucfs.gll.prefix-scc" to "true",
            "ucfs.reach.factor-final-keys" to "true","ucfs.gll.share-completion-ends" to "true",
            "ucfs.reach.factor-empty-keys" to all.toString(),"ucfs.gll.accepted-columns" to columns.toString())
        val old=values.keys.associateWith {System.getProperty(it)}
        try {values.forEach{(k,v)->System.setProperty(k,v)};body()}
        finally {old.forEach{(k,v)->if(v==null)System.clearProperty(k) else System.setProperty(k,v)}}
    }
    private fun oracle(edges:Set<Triple<Int,String,Int>>):Set<Pair<Int,Int>> {
        val relation=(0..3).mapTo(HashSet()) {it to it}
        for((a,label,b)in edges)if(label=="n")relation.add(a to b)
        var changed:Boolean
        do {
            changed=false;val old=relation.toList()
            for((a,b)in old)for((c,d)in old)if(b==c)changed=relation.add(a to d)||changed
            for(open in edges.filter{it.second=="op--0"})for(close in edges.filter{it.second=="cp--0"})
                if(open.third to close.first in relation)changed=relation.add(open.first to close.third)||changed
        }while(changed)
        return relation
    }
    @Test fun independentDyckOracleCoversEachOptInBothAndBatchedVirtualViews() {
        val random=Random(501)
        repeat(20) {case ->
            val input=CallLoopInputGraph();val edges=HashSet<Triple<Int,String,Int>>()
            for(v in 0..3) {
                input.addStartVertex(v);input.addVertex(v)
                for(open in listOf(false,true))if(random.nextBoolean()) {
                    input.addCallLoops(v,open,BitSet().apply{set(0)})
                    edges.add(Triple(v,if(open)"op--0" else "cp--0",v))
                }
            }
            repeat(12){edges.add(Triple(random.nextInt(4),listOf("n","op--0","cp--0").random(random),random.nextInt(4)))}
            for((a,label,b)in edges)input.addEdge(a,TerminalInputLabel(Term(label)),b)
            val expected=oracle(edges);val root=grammar()
            assertEquals(expected,Gll.gll(root,input,false).parse().mapTo(HashSet()){it.inputFrom to it.inputTo})
            for(all in listOf(false,true))for(columns in listOf(false,true))mode(all,columns) {
                assertEquals(expected,Gll.gll(root,input,true).parse().mapTo(HashSet()){it.inputFrom to it.inputTo},"case=$case all=$all columns=$columns")
            }
            mode(true,true) {
                val batched=HashSet<Pair<Int,Int>>()
                BatchedGll.forEachBatch(root,input,2,reachabilityOnly=true){roots->roots.forEach{batched.add(it.inputFrom to it.inputTo)}}
                assertEquals(expected,batched,"batched case=$case")
            }
        }
    }
    private fun smallInput()=CallLoopInputGraph().apply {
        addStartVertex(0);addVertex(0);addVertex(1)
        addEdge(0,TerminalInputLabel(Term("n")),1)
        addEdge(1,TerminalInputLabel(Term("n")),1)
    }
    private fun checkMode(parser:Gll<Int,TerminalInputLabel>,enabled:Boolean) {
        val cache=assertNotNull(parser.ctx.recognitionCompletions)
        val owner=parser.ctx.gss.nodes.values.single{it.rsm==parser.ctx.fictiveStartState && it.inputPosition==0}
        val before=cache.acceptedColumnHits
        repeat(16){assertTrue(cache.wasAcceptedAt(owner,parser.ctx.fictiveFinalState,1))}
        if(enabled)assertTrue(cache.acceptedColumnHits>before) else assertEquals(0L,cache.acceptedColumnHits)
    }
    @Test fun factoryCapturesColumnsAcrossPropertyChangesAndRepeatedFreshContexts() {
        for(enabled in listOf(false,true))mode(true,enabled) {
            val parser=Gll.gll(grammar(),smallInput(),true)
            System.setProperty("ucfs.gll.accepted-columns",(!enabled).toString())
            val expected=setOf(0 to 0,0 to 1)
            assertEquals(expected,parser.parse().mapTo(HashSet()){it.inputFrom to it.inputTo});checkMode(parser,enabled)
            val first=parser.ctx
            assertEquals(expected,parser.parse().mapTo(HashSet()){it.inputFrom to it.inputTo});checkMode(parser,enabled)
            assertNotSame(first,parser.ctx)
        }
    }
    @Test fun publicContextReplacementUsesReplacementColumnCaptureOnRepeat()=mode(true,true) {
        val root=grammar();val input=smallInput();val parser=Gll.gll(root,input,true)
        System.setProperty("ucfs.gll.accepted-columns","false")
        val replacement=Gll.gll(root,input,true)
        parser.ctx=replacement.ctx
        System.setProperty("ucfs.gll.accepted-columns","true")
        repeat(2){assertEquals(setOf(0 to 0,0 to 1),parser.parse().mapTo(HashSet()){it.inputFrom to it.inputTo});checkMode(parser,false)}
    }
}
