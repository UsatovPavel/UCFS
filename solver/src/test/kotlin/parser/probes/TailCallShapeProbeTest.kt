package parser.probes

import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import parser.storage.descriptor.handledDescriptorsForProbe

/** Old GLL + two explicitly equivalent RSMs; scientific control, not the normalizer. */
class TailCallShapeProbeTest {
    private fun dyck(looped:Boolean):RsmState {
        val a=Nonterminal("S");val s=RsmState(a,isStart=true,isFinal=true);a.startState=s
        val tail=if(looped)s else RsmState(a)
        if(!looped)tail.addEdge(a,RsmState(a,isFinal=true))
        s.addEdge(Term("n"),tail)
        val opened=RsmState(a);val close=RsmState(a)
        s.addEdge(Term("a"),opened);opened.addEdge(a,close);close.addEdge(Term("b"),tail)
        val w=Nonterminal("start");w.startState=RsmState(w,isStart=true)
        w.startState.addEdge(a,RsmState(w,isFinal=true));return w.startState
    }
    @Test fun aNeutralChainKeepsAnswersWithFarFewerGssFrames() {
        val length=80
        val input=InputGraph<Int,TerminalInputLabel>().apply {
            addStartVertex(0);for(i in 0 until length)addEdge(i,TerminalInputLabel(Term("n")),i+1)
        }
        val old=Gll.gll(dyck(false),input,true);val expected=old.parse().map{it.inputFrom to it.inputTo}.toSet()
        val loop=Gll.gll(dyck(true),input,true);val actual=loop.parse().map{it.inputFrom to it.inputTo}.toSet()
        assertEquals((0..length).map{0 to it}.toSet(),expected);assertEquals(expected,actual)
        assertTrue(old.ctx.gss.nodes.size>loop.ctx.gss.nodes.size*20)
        println("TailCallShape framesOld=${old.ctx.gss.nodes.size} framesLoop=${loop.ctx.gss.nodes.size} pairs=${actual.size}")
    }
    @Test fun bothShapesMatchAnIndependentDyckAndNeutralRelation() {
        val random=Random(107)
        repeat(30){case ->
            val input=InputGraph<Int,TerminalInputLabel>();(0..3).forEach(input::addStartVertex)
            val edges=mutableSetOf<Triple<Int,String,Int>>()
            repeat(14){edges.add(Triple(random.nextInt(4),listOf("a","b","n").random(random),random.nextInt(4)))}
            edges.forEach{(from,label,to)->input.addEdge(from,TerminalInputLabel(Term(label)),to)}
            val relation=(0..3).mapTo(mutableSetOf()){it to it}
            relation.addAll(edges.filter{it.second=="n"}.map{it.first to it.third})
            var changed:Boolean
            do {
                changed=false;val old=relation.toSet()
                for(l in old)for(r in old)if(l.second==r.first && relation.add(l.first to r.second))changed=true
                for(a in edges.filter{it.second=="a"})for(b in edges.filter{it.second=="b"})
                    if((a.third to b.first)in old && relation.add(a.first to b.third))changed=true
            }while(changed)
            for(looped in listOf(false,true))assertEquals(relation,Gll.gll(dyck(looped),input,true).parse().map{it.inputFrom to it.inputTo}.toSet(),"case=$case loop=$looped")
        }
    }
    @Test fun balancedSelfLoopsExposeInternalOriginsInBothShapes() {
        val length=30
        val input=InputGraph<Int,TerminalInputLabel>().apply {
            addStartVertex(0)
            for(i in 0..length) {
                addVertex(i)
                addEdge(i,TerminalInputLabel(Term("a")),i)
                addEdge(i,TerminalInputLabel(Term("b")),i)
                if(i<length)addEdge(i,TerminalInputLabel(Term("n")),i+1)
            }
        }
        val old=Gll.gll(dyck(false),input,true)
        val loop=Gll.gll(dyck(true),input,true)
        val expected=(0..length).map{0 to it}.toSet()
        assertEquals(expected,old.parse().map{it.inputFrom to it.inputTo}.toSet())
        assertEquals(expected,loop.parse().map{it.inputFrom to it.inputTo}.toSet())
        // Scientific diagnostic: balanced calls at every position may retain
        // the internal origins which the neutral-only control can eliminate.
        // Do not extrapolate its twentyfold frame reduction to these graphs.
        println("TailCallSelfLoops framesOld=${old.ctx.gss.nodes.size} framesLoop=${loop.ctx.gss.nodes.size} "+
            "descriptorsOld=${handledDescriptorsForProbe(old.ctx.descriptors).size} "+
            "descriptorsLoop=${handledDescriptorsForProbe(loop.ctx.descriptors).size} "+
            "rangesOld=${old.ctx.sppfStorage.internedNodeCount} "+
            "rangesLoop=${loop.ctx.sppfStorage.internedNodeCount} pairs=${expected.size}")
    }
}
