package parser.continuation

import java.util.BitSet
import kotlin.random.Random
import kotlin.test.*
import org.junit.jupiter.api.Test
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.Edge
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import parser.storage.descriptor.handledDescriptorsForProbe

/** Endpoint and storage controls for opt-in compact return/terminal composition. */
class ReturnTerminalStepTest {
    private data class Machine(val start:RsmState,val returns:Set<RsmState>)
    private fun wrap(nt:Nonterminal):RsmState {
        val w=Nonterminal("fictiveStart");w.startState=RsmState(w,isStart=true)
        w.startState.addEdge(nt,RsmState(w,isFinal=true));return w.startState
    }
    private fun machine(width:Int):Machine {
        val s=Nonterminal("S");s.startState=RsmState(s,isStart=true,isFinal=true)
        val tail=RsmState(s);tail.addEdge(s,RsmState(s,isFinal=true))
        s.startState.addEdge(Term("n"),tail)
        val returns=mutableSetOf<RsmState>()
        repeat(width){i ->
            val call=RsmState(s);val returned=RsmState(s);returns.add(returned)
            s.startState.addEdge(Term("o$i"),call);call.addEdge(s,returned)
            returned.addEdge(Term("c$i"),tail)
        }
        return Machine(wrap(s),returns)
    }
    private fun parser(start:RsmState,input:InputGraph<Int,TerminalInputLabel>,enabled:Boolean,
                       reach:Boolean=true,compact:Boolean=true):Gll<Int,TerminalInputLabel> {
        val properties=mapOf("ucfs.reach.compact" to compact.toString(),
            "ucfs.gll.return-terminal-step" to enabled.toString())
        val old=properties.keys.associateWith{System.getProperty(it)}
        try {
            properties.forEach{(key,value)->System.setProperty(key,value)}
            return Gll.gll(start,input,reach)
        }finally{old.forEach{(key,value)->if(value==null)System.clearProperty(key)else System.setProperty(key,value)}}
        // parse() intentionally runs after restoration: factory must snapshot.
    }
    @Test fun skipsReturnSlotDescriptorsWhileKeepingTheSameCompletedPairs() {
        val width=64;val length=8;val m=machine(width)
        val input=InputGraph<Int,TerminalInputLabel>().apply {
            addStartVertex(0);addVertex(1000)
            for(i in 1..length+1)addVertex(i)
            repeat(width){i->addEdge(0,TerminalInputLabel(Term("o$i")),1)}
            for(vertex in 1..length+1) {
                if(vertex<=length)addEdge(vertex,TerminalInputLabel(Term("n")),vertex+1)
                repeat(width){i->addEdge(vertex,TerminalInputLabel(Term("c$i")),1000)}
            }
        }
        val old=parser(m.start,input,false);val candidate=parser(m.start,input,true)
        val expected=setOf(0 to 0,0 to 1000)
        assertEquals(expected,old.parse().map{it.inputFrom to it.inputTo}.toSet())
        assertEquals(expected,candidate.parse().map{it.inputFrom to it.inputTo}.toSet())
        val oldHandled=handledDescriptorsForProbe(old.ctx.descriptors)
        val newHandled=handledDescriptorsForProbe(candidate.ctx.descriptors)
        assertEquals(width*(length+1),oldHandled.count{it.rsmState in m.returns})
        assertEquals(0,newHandled.count{it.rsmState in m.returns})
        assertTrue(candidate.ctx.returnTerminalStep)
        assertEquals(oldHandled.size-width*(length+1),newHandled.size)
        println("ReturnTerminalStep oldReturnDescriptors=${width*(length+1)} newReturnDescriptors=0 "+
            "oldTotal=${oldHandled.size} newTotal=${newHandled.size} pairs=${expected.size}")
    }
    private fun simple(shape:String):Machine {
        val a=Nonterminal("A");a.startState=RsmState(a,isStart=true)
        val b=Nonterminal("B");b.startState=RsmState(b,isStart=true,isFinal=true)
        val call=RsmState(a);val returned=RsmState(a,isFinal=shape=="final")
        val end=RsmState(a,isFinal=true)
        a.startState.addEdge(Term("open"),call);call.addEdge(b,returned)
        returned.addEdge(Term(if(shape=="indexed")"cp--07" else "close"),end)
        if(shape=="nonterminal")returned.addEdge(b,end)
        if(shape=="multiple")returned.addEdge(Term("other"),end)
        return Machine(wrap(a),setOf(returned))
    }
    private fun oneOpen()=InputGraph<Int,TerminalInputLabel>().apply {
        addStartVertex(0);addEdge(0,TerminalInputLabel(Term("open")),1)
    }
    @Test fun aFinalReturnStateKeepsItsAcceptanceBeforeTheTerminal() {
        val m=simple("final")
        assertEquals(setOf(0 to 1),parser(m.start,oneOpen(),true).parse().map{it.inputFrom to it.inputTo}.toSet())
    }
    @Test fun aReturnStateWithAnNtAlternativeKeepsThatAlternative() {
        val m=simple("nonterminal")
        assertEquals(setOf(0 to 1),parser(m.start,oneOpen(),true).parse().map{it.inputFrom to it.inputTo}.toSet())
    }
    @Test fun aReturnStateWithMultipleTerminalsKeepsTheNonfirstMatch() {
        val m=simple("multiple");val input=oneOpen().apply{addEdge(1,TerminalInputLabel(Term("other")),2)}
        assertEquals(setOf(0 to 2),parser(m.start,input,true).parse().map{it.inputFrom to it.inputTo}.toSet())
    }
    @Test fun virtualTerminalAliasesUseTheIndexedInputCapability() {
        val m=simple("indexed")
        val input=CallLoopInputGraph().apply {
            addStartVertex(0);addEdge(0,TerminalInputLabel(Term("open")),1)
            addEdge(1,TerminalInputLabel(Term("cp--07")),2)
            addEdge(1,TerminalInputLabel(Term("cp--07")),3)
            addCallLoops(1,false,BitSet().apply{set(7)})
        }
        val expected=setOf(0 to 1,0 to 2,0 to 3)
        assertEquals(expected,parser(m.start,input,false).parse().map{it.inputFrom to it.inputTo}.toSet())
        val candidate=parser(m.start,input,true)
        assertEquals(expected,candidate.parse().map{it.inputFrom to it.inputTo}.toSet())
        assertEquals(0,handledDescriptorsForProbe(candidate.ctx.descriptors).count{it.rsmState in m.returns})
    }
    @Test fun freshPopAndHistoricalReplayEachKeepTheirDistinctAcceptingTarget() {
        val a=Nonterminal("A");a.startState=RsmState(a,isStart=true)
        val b=Nonterminal("B");b.startState=RsmState(b,isStart=true,isFinal=true)
        val end=RsmState(a,isFinal=true);val returns=mutableSetOf<RsmState>()
        repeat(2){index ->
            val call=RsmState(a);val returned=RsmState(a);returns.add(returned)
            a.startState.addEdge(Term("o$index"),call)
            call.addEdge(b,returned);returned.addEdge(Term("c$index"),end)
        }
        val input=InputGraph<Int,TerminalInputLabel>().apply {
            addStartVertex(0)
            repeat(2){index ->
                addEdge(0,TerminalInputLabel(Term("o$index")),1)
                addEdge(1,TerminalInputLabel(Term("c$index")),index+2)
            }
        }
        // With the existing addLast/removeLast worklist, B completes for the first
        // caller before the second caller registers its edge and replays B's pop.
        val start=wrap(a);val expected=setOf(0 to 2,0 to 3)
        val baseline=parser(start,input,false);val candidate=parser(start,input,true)
        assertEquals(expected,baseline.parse().map{it.inputFrom to it.inputTo}.toSet())
        assertEquals(expected,candidate.parse().map{it.inputFrom to it.inputTo}.toSet())
        assertEquals(2,handledDescriptorsForProbe(baseline.ctx.descriptors).count{it.rsmState in returns})
        assertEquals(0,handledDescriptorsForProbe(candidate.ctx.descriptors).count{it.rsmState in returns})
    }
    @Test fun malformedIndexedMatchesKeepTheExistingWrongTerminalException() {
        val m=simple("ordinary")
        val input=object:InputGraph<Int,TerminalInputLabel>(),ITerminalIndexedInputGraph<Int,TerminalInputLabel> {
            override fun getEdgesMatching(from:Int,terminal:ITerminal):List<Edge<Int,TerminalInputLabel>> =
                if(from==1 && terminal==Term("close"))listOf(Edge(TerminalInputLabel(Term("wrong")),2))
                else getEdges(from).filter{it.label.terminal==terminal}
        }.apply{addStartVertex(0);addEdge(0,TerminalInputLabel(Term("open")),1)}
        for(enabled in listOf(false,true)) {
            val failure=assertFailsWith<IllegalArgumentException>{parser(m.start,input,enabled).parse()}
            assertEquals("indexed graph returned an edge with the wrong terminal",failure.message)
        }
    }
    @Test fun fullForestAndNoncompactModesKeepTheExistingExecution() {
        val m=machine(2);val input=InputGraph<Int,TerminalInputLabel>().apply {
            addStartVertex(0);addEdge(0,TerminalInputLabel(Term("o0")),1)
            addEdge(1,TerminalInputLabel(Term("c0")),2)
        }
        val full=parser(m.start,input,true,reach=false)
        val ranges=parser(m.start,input,true,compact=false)
        assertFalse(full.ctx.returnTerminalStep)
        assertFalse(ranges.ctx.returnTerminalStep)
        val expected=setOf(0 to 0,0 to 2)
        assertEquals(expected,full.parse().map{it.inputFrom to it.inputTo}.toSet())
        assertEquals(expected,ranges.parse().map{it.inputFrom to it.inputTo}.toSet())
        assertTrue(handledDescriptorsForProbe(full.ctx.descriptors).any{it.rsmState in m.returns})
        assertTrue(handledDescriptorsForProbe(ranges.ctx.descriptors).any{it.rsmState in m.returns})
    }
    @Test fun bothModesMatchAnIndependentDyckAndNeutralOracle() {
        val random=Random(193)
        repeat(30){case ->
            val m=machine(2);val edges=mutableSetOf<Triple<Int,String,Int>>()
            repeat(14){edges.add(Triple(random.nextInt(4),listOf("o0","c0","o1","c1","n","noise").random(random),random.nextInt(4)))}
            val input=InputGraph<Int,TerminalInputLabel>();(0..3).forEach(input::addStartVertex)
            edges.forEach{(from,label,to)->input.addEdge(from,TerminalInputLabel(Term(label)),to)}
            val relation=(0..3).mapTo(mutableSetOf()){it to it}
            relation.addAll(edges.filter{it.second=="n"}.map{it.first to it.third})
            var changed:Boolean
            do {
                changed=false;val before=relation.toSet()
                for((from,middle)in before)for((other,to)in before)
                    if(middle==other && relation.add(from to to))changed=true
                for(index in 0..1)for(open in edges.filter{it.second=="o$index"})for(close in edges.filter{it.second=="c$index"})
                    if((open.third to close.first)in before && relation.add(open.first to close.third))changed=true
            }while(changed)
            for(enabled in listOf(false,true))assertEquals(relation,
                parser(m.start,input,enabled).parse().map{it.inputFrom to it.inputTo}.toSet(),"case=$case enabled=$enabled")
        }
    }
}
