package parser.recognition

import java.util.BitSet
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import org.ucfs.sppf.node.EmptyType
import org.ucfs.sppf.node.RangeSppfNode
import org.ucfs.sppf.node.TerminalType
import parser.storage.descriptor.handledDescriptorsForProbe

class CompactRecognitionTest {
    private fun <T> mode(compact:Boolean,body:()->T):T {
        val key="ucfs.reach.compact";val old=System.getProperty(key)
        try {System.setProperty(key,compact.toString());return body()}
        finally {if(old==null)System.clearProperty(key)else System.setProperty(key,old)}
    }
    private fun <T> withoutLookahead(body:()->T):T {
        // Keep the prefix-storage cost control independent of return optimizations.
        val keys=listOf("ucfs.gll.return-lookahead","ucfs.gll.return-terminal-step")
        val old=keys.associateWith{System.getProperty(it)}
        try{keys.forEach{System.setProperty(it,"false")};return body()}
        finally{old.forEach{(key,value)->if(value==null)System.clearProperty(key)else System.setProperty(key,value)}}
    }
    private fun nt(name:String,nullable:Boolean=false):Nonterminal = Nonterminal(name).also {
        it.startState=RsmState(it,isStart=true,isFinal=nullable)
    }
    private fun wrap(s:Nonterminal):RsmState {
        val w=nt("start");w.startState.addEdge(s,RsmState(w,isFinal=true));return w.startState
    }
    private fun pairs(roots:Set<RangeSppfNode<Int>>) = roots.map {it.inputFrom to it.inputTo}.toSet()
    private fun deadReturns():Pair<RsmState,InputGraph<Int,TerminalInputLabel>> {
        val a=nt("A");a.startState.addEdge(Term("normal"),RsmState(a,isFinal=true))
        val s=nt("S");val end=RsmState(s,isFinal=true)
        repeat(128) {i -> val close=RsmState(s);s.startState.addEdge(a,close);close.addEdge(Term("missing$i"),end)}
        s.startState.addEdge(Term("good"),end)
        val input=InputGraph<Int,TerminalInputLabel>().apply {
            addStartVertex(0);addEdge(0,TerminalInputLabel(Term("normal")),1);addEdge(0,TerminalInputLabel(Term("good")),2)
        }
        return wrap(s) to input
    }
    @Test
    fun keepsTheSameAnswerWithoutRetainingDeadPrefixRanges() = withoutLookahead {
        val (start,input)=deadReturns()
        val baseline=mode(false){Gll.gll(start,input,true).also {assertEquals(setOf(0 to 2),pairs(it.parse()))}}
        val candidate=mode(true){Gll.gll(start,input,true).also {assertEquals(setOf(0 to 2),pairs(it.parse()))}}
        val old=baseline.ctx.sppfStorage.internedNodeCount
        val compact=candidate.ctx.sppfStorage.internedNodeCount
        assertTrue(old>compact*4,"mode ignored or prefix ranges retained: old=$old compact=$compact")
        println("CompactRangeRetention old=$old compact=$compact")
    }
    @Test
    fun allControlDescriptorsShareOneEmptyMarker() = withoutLookahead {
        val (start,input)=deadReturns()
        val candidate=mode(true){Gll.gll(start,input,true).also {it.parse()}}
        val keys=handledDescriptorsForProbe(candidate.ctx.descriptors)
        assertTrue(keys.size>100)
        assertTrue(keys.all {it.sppfNode.type is EmptyType},"compact control descriptor retained a prefix range")
        val markers=Collections.newSetFromMap(IdentityHashMap<RangeSppfNode<Int>,Boolean>())
        keys.forEach {markers.add(it.sppfNode)}
        assertEquals(1,markers.size,"empty marker allocated per descriptor instead of per context")
    }
    private fun recursiveGrammar(balanced:Boolean):RsmState {
        val s=nt("S",balanced);val mid=RsmState(s);val close=RsmState(s);val end=RsmState(s,isFinal=true)
        if(balanced) {
            s.startState.addEdge(Term("a"),mid);mid.addEdge(s,close);close.addEdge(Term("b"),end)
        } else {
            s.startState.addEdge(s,mid);mid.addEdge(s,end);s.startState.addEdge(Term("a"),end)
        }
        return wrap(s)
    }
    @Test
    fun nullableAndLeftRecursivePairsMatchIndependentRelations() {
        val random=Random(101);val internKey="ucfs.reach.intern";val previous=System.getProperty(internKey)
        try {
            repeat(24){case ->
                val balanced=case%2==0
                val input=InputGraph<Int,TerminalInputLabel>();(0..3).forEach(input::addStartVertex)
                val edges=mutableSetOf<Triple<Int,String,Int>>()
                repeat(14){edges.add(Triple(random.nextInt(4),if(random.nextBoolean())"a" else "b",random.nextInt(4)))}
                edges.forEach{(from,label,to)->input.addEdge(from,TerminalInputLabel(Term(label)),to)}
                val relation=if(balanced)(0..3).mapTo(mutableSetOf()){it to it}
                    else edges.filter{it.second=="a"}.mapTo(mutableSetOf()){it.first to it.third}
                var changed:Boolean
                do {
                    changed=false;val old=relation.toSet()
                    if(balanced) {
                        for(a in edges.filter{it.second=="a"})for(b in edges.filter{it.second=="b"})
                            if((a.third to b.first)in old && relation.add(a.first to b.third))changed=true
                    } else for(left in old)for(right in old)
                        if(left.second==right.first && relation.add(left.first to right.second))changed=true
                }while(changed)
                for(intern in listOf(true,false))for(compact in listOf(false,true)) {
                    System.setProperty(internKey,intern.toString())
                    val actual=mode(compact){pairs(Gll.gll(recursiveGrammar(balanced),input,true).parse())}
                    assertEquals(relation,actual,"case=$case compact=$compact intern=$intern")
                }
            }
        }finally{if(previous==null)System.clearProperty(internKey)else System.setProperty(internKey,previous)}
    }
    @Test
    fun virtualCallLoopsAndNumericAliasesRemainVisible() {
        for(ordinaryAlias in listOf(false,true)) {
            val input=CallLoopInputGraph().apply {
                addStartVertex(0);addEdge(0,TerminalInputLabel(Term("normal")),1)
                addCallLoops(0,true,BitSet().apply{set(7)});addCallLoops(1,false,BitSet().apply{set(7)})
                if(ordinaryAlias)addEdge(0,TerminalInputLabel(Term("op--07")),0)
            }
            val a=nt("A");a.startState.addEdge(Term("normal"),RsmState(a,isFinal=true))
            val s=nt("S");val opened=RsmState(s);val close=RsmState(s)
            s.startState.addEdge(Term("op--07"),opened);opened.addEdge(a,close);close.addEdge(Term("cp--7"),RsmState(s,isFinal=true))
            val start=wrap(s)
            for(compact in listOf(false,true))assertEquals(setOf(0 to 1),mode(compact){pairs(Gll.gll(start,input,true).parse())})
        }
    }
    private fun lateReplay():Pair<RsmState,InputGraph<Int,TerminalInputLabel>> {
        val a=nt("A",true);a.startState.addEdge(Term("a"),RsmState(a,isFinal=true))
        val x=nt("X");val y=nt("Y");val s=nt("S");val end=RsmState(s,isFinal=true)
        for((callee,label)in listOf(x to "b",y to "c")) {
            val next=RsmState(callee);callee.startState.addEdge(a,next);next.addEdge(Term(label),RsmState(callee,isFinal=true))
            s.startState.addEdge(callee,end)
        }
        val input=InputGraph<Int,TerminalInputLabel>().apply{
            addStartVertex(0)
            for((from,label,to)in listOf(Triple(0,"a",1),Triple(1,"b",2),Triple(1,"c",3),Triple(0,"b",4),Triple(0,"c",5)))
                addEdge(from,TerminalInputLabel(Term(label)),to)
        }
        return wrap(s) to input
    }
    @Test
    fun lateGssEdgesReplayBothNullableAndNonnullablePastPops() {
        val(start,input)=lateReplay()
        for(compact in listOf(false,true))assertEquals(setOf(0 to 2,0 to 3,0 to 4,0 to 5),mode(compact){pairs(Gll.gll(start,input,true).parse())})
    }
    private fun origins(roots:Set<RangeSppfNode<Int>>):Set<Triple<Int,String,Int>> {
        val seen=Collections.newSetFromMap(IdentityHashMap<RangeSppfNode<Int>,Boolean>());val pending=ArrayDeque(roots)
        val result=mutableSetOf<Triple<Int,String,Int>>()
        while(pending.isNotEmpty()){
            val node=pending.removeLast();if(!seen.add(node))continue
            val type=node.type
            if(type is TerminalType<*>)result.add(Triple(node.inputFrom,type.terminal.toString(),node.inputTo))
            node.children.forEach(pending::addLast)
        }
        return result
    }
    @Test
    fun fullForestContractIsUnaffectedByTheRecognitionOption() {
        val(start,input)=lateReplay()
        val baseline=mode(false){Gll.gll(start,input,false).parse()}
        val full=mode(true){Gll.gll(start,input,false).parse()}
        assertEquals(pairs(baseline),pairs(full));assertEquals(origins(baseline),origins(full))
        assertEquals(5,origins(full).size);assertTrue(full.any{it.children.isNotEmpty()})
    }
}
