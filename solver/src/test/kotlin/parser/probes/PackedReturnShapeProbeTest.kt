package parser.probes

import kotlin.test.*
import org.junit.jupiter.api.Test
import org.ucfs.gss.GssNode
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import org.ucfs.sppf.node.EmptyType
import org.ucfs.sppf.node.RangeSppfNode
import parser.storage.descriptor.handledDescriptorsForProbe

/** Existing GLL only. Counts possible groups, not an implemented compression. */
class PackedReturnShapeProbeTest {
    private fun grammar(width:Int):RsmState {
        val s=Nonterminal("S");s.startState=RsmState(s,isStart=true,isFinal=true)
        val tail=RsmState(s);val end=RsmState(s,isFinal=true);tail.addEdge(s,end)
        for(i in 0 until width) {
            val call=RsmState(s);val returned=RsmState(s)
            s.startState.addEdge(Term("o$i"),call)
            call.addEdge(s,returned);returned.addEdge(Term("c$i"),tail)
        }
        val start=Nonterminal("fictiveStart");start.startState=RsmState(start,isStart=true)
        start.startState.addEdge(s,RsmState(start,isFinal=true));return start.startState
    }
    private fun input(sources:List<Int>,opens:List<Int>,closes:List<Int>) =
        InputGraph<Int,TerminalInputLabel>().apply {
            addVertex(1);addVertex(2)
            for(source in sources) {
                addStartVertex(source)
                opens.forEach{addEdge(source,TerminalInputLabel(Term("o$it")),1)}
            }
            closes.forEach{addEdge(1,TerminalInputLabel(Term("c$it")),2)}
        }
    private fun <T> compact(body:()->T):T {
        val settings=mapOf("ucfs.reach.compact" to "true","ucfs.gll.return-terminal-step" to "false")
        val old=settings.keys.associateWith{System.getProperty(it)}
        try {settings.forEach{(key,value)->System.setProperty(key,value)};return body()}
        finally {old.forEach{(key,value)->if(value==null)System.clearProperty(key)else System.setProperty(key,value)}}
    }
    private data class CallerPrefix(val caller:GssNode<Int>,val prefix:RangeSppfNode<Int>)
    private data class Counts(val physical:Int,val groups:Int,val maxSlots:Int,val eligibleMaxSlots:Int,val returnDescriptors:Int)
    private fun count(gll:Gll<Int,TerminalInputLabel>):Counts {
        var physical=0;var groups=0;var maxSlots=0;var eligibleMax=0
        val eligibleStates=mutableSetOf<RsmState>()
        for(callee in gll.ctx.gss.nodes.values) {
            val grouped=HashMap<CallerPrefix,MutableSet<RsmState>>()
            for(edge in callee.outgoingEdges) {
                assertTrue(edge.matchedRange.type is EmptyType)
                assertSame(gll.ctx.recognitionEmpty,edge.matchedRange)
                physical++
                grouped.getOrPut(CallerPrefix(edge.gssNode,edge.matchedRange)){mutableSetOf()}.add(edge.state)
            }
            groups+=grouped.size
            for(slots in grouped.values) {
                maxSlots=maxOf(maxSlots,slots.size)
                val first=slots.first()
                if(!first.isFinal && first.nonterminalEdgesStorage.isEmpty() && first.terminalEdgesStorage.size==1) {
                    val target=first.terminalEdgesStorage.single().destinationState
                    if(slots.all{!it.isFinal && it.nonterminalEdgesStorage.isEmpty() &&
                            it.terminalEdgesStorage.size==1 && it.terminalEdgesStorage.single().destinationState===target}) {
                        eligibleMax=maxOf(eligibleMax,slots.size)
                        eligibleStates.addAll(slots)
                    }
                }
            }
        }
        return Counts(physical,groups,maxSlots,eligibleMax,
            handledDescriptorsForProbe(gll.ctx.descriptors).count{it.rsmState in eligibleStates})
    }
    @Test fun manySlotsShareOneCallerAndPrefixInTheExistingGss() = compact {
        val width=256
        val gll=Gll.gll(grammar(width),input(listOf(0),(0 until width).toList(),(0 until width).toList()),true)
        assertEquals(setOf(0 to 0,0 to 2),gll.parse().map{it.inputFrom to it.inputTo}.toSet())
        val counts=count(gll)
        // N close-return edges + one wrapper edge + one tail edge.
        assertEquals(width+2,counts.physical)
        assertEquals(3,counts.groups)
        assertEquals(width,counts.maxSlots)
        assertEquals(width,counts.eligibleMaxSlots)
        assertEquals(width,counts.returnDescriptors)
        println("PackedReturnShape width=$width physicalEdges=${counts.physical} possibleGroups=${counts.groups} "+
            "maxSlots=${counts.maxSlots} eligibleTerminalContinuationSlots=${counts.eligibleMaxSlots} "+
            "eligibleReturnDescriptors=${counts.returnDescriptors}")
    }
    @Test fun equalCardinalityDoesNotMakeDifferentReturnLabelsInterchangeable() = compact {
        data class Case(val opens:List<Int>,val closes:List<Int>,val matches:Boolean)
        val cases=listOf(Case(listOf(0),listOf(1),false),Case(listOf(63),listOf(64),false),
            Case(listOf(64),listOf(64),true),Case(listOf(127),listOf(127),true),
            Case(listOf(1,127),listOf(63,127),true),Case(listOf(64),emptyList(),false),
            Case(emptyList(),listOf(64),false))
        for(case in cases) {
            val actual=Gll.gll(grammar(128),input(listOf(0),case.opens,case.closes),true)
                .parse().map{it.inputFrom to it.inputTo}.toSet()
            val expected=if(case.matches)setOf(0 to 0,0 to 2)else setOf(0 to 0)
            assertEquals(expected,actual,"$case")
        }
    }
    @Test fun aSharedCalleeStillHasDifferentCallerGroups() = compact {
        val width=128
        val gll=Gll.gll(grammar(width),input(listOf(0,10),(0 until width).toList(),(0 until width).toList()),true)
        assertEquals(setOf(0 to 0,0 to 2,10 to 10,10 to 2),gll.parse().map{it.inputFrom to it.inputTo}.toSet())
        val counts=count(gll)
        assertEquals(2*width+4,counts.physical)
        assertEquals(6,counts.groups)
        assertEquals(width,counts.eligibleMaxSlots)
        assertEquals(2*width,counts.returnDescriptors)
        println("PackedReturnCallers sources=2 width=$width physicalEdges=${counts.physical} possibleGroups=${counts.groups} "+
            "eligibleReturnDescriptors=${counts.returnDescriptors}")
    }
}
