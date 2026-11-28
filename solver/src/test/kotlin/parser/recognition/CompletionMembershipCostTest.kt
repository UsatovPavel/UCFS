package parser.recognition

import org.junit.jupiter.api.Test
import org.ucfs.descriptors.lastId
import org.ucfs.descriptors.Descriptor
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.*

/** Old APIs only. Source preparation, NOT compiled/executed or an actual RED. */
class CompletionMembershipCostTest {
    private class Vertex(val number:Int) {
        override fun hashCode()=0
        override fun equals(other:Any?):Boolean {
            equalities++
            return other is Vertex && number==other.number
        }
        override fun toString()="v$number"
        companion object { var equalities=0L }
    }
    @Test fun completedFinalReplaysAvoidTheLargeGlobalDescriptorCollisionCluster() {
        val flags=mapOf("ucfs.reach.compact" to "true","ucfs.reach.endpoint-pops" to "true",
            "ucfs.gll.prefix-scc" to "false","ucfs.gll.return-terminal-step" to "false",
            "ucfs.gll.grouped-returns" to "false","ucfs.gll.return-lookahead" to "false",
            "ucfs.reach.intern" to "true")
        val old=flags.keys.associateWith { System.getProperty(it) }
        try {
            flags.forEach { (k,v)->System.setProperty(k,v) }
            val a=Nonterminal("A");a.startState=RsmState(a,isStart=true,isFinal=true)
            val called=RsmState(a);val accepted=RsmState(a,isFinal=true)
            a.startState.addEdge(Term("a"),called);called.addEdge(a,accepted)
            val root=Nonterminal("root");root.startState=RsmState(root,isStart=true)
            root.startState.addEdge(a,RsmState(root,isFinal=true))
            val vertices=(0..64).map(::Vertex)
            val graph=InputGraph<Vertex,TerminalInputLabel>().apply {
                addStartVertex(vertices[0])
                repeat(64) { addEdge(vertices[it],TerminalInputLabel(Term("a")),vertices[it+1]) }
            }
            System.setProperty("ucfs.reach.endpoint-pops","false")
            val reference=Gll.gll(root.startState,graph,true)
            val expected=(0..64).mapTo(mutableSetOf()) { 0 to it }
            assertEquals(expected,reference.parse().map { it.inputFrom.number to it.inputTo.number }.toSet())
            val referenceKeys=reference.ctx.descriptors.handledEntryCount
            System.setProperty("ucfs.reach.endpoint-pops","true")
            val parser=Gll.gll(root.startState,graph,true)
            assertEquals((0..64).mapTo(mutableSetOf()) { 0 to it },
                parser.parse().map { it.inputFrom.number to it.inputTo.number }.toSet())
            val caller=parser.ctx.gss.nodes.values.single {
                it.rsm===a.startState && it.inputPosition.number==0
            }
            assertTrue(parser.ctx.descriptors.handledEntryCount>2000,
                "keep the old handled keys; the candidate changes positive lookup only")
            assertEquals(referenceKeys,parser.ctx.descriptors.handledEntryCount,
                "the selected change must retain every original handled key")
            Vertex.equalities=0
            for(end in 1..64) parser.ctx.descriptors.add(
                Descriptor(Vertex(end),caller,accepted,parser.ctx.recognitionEmpty))
            val comparisons=Vertex.equalities
            assertNull(parser.ctx.descriptors.nextToHandle(),"these exact keys were already handled")
            println("CompletionMembership replayVertexEqualities=$comparisons")
            assertTrue(comparisons<16384,
                "known accepting keys still probe the whole global descriptor collision cluster")
        } finally {
            old.forEach { (k,v)->if(v==null)System.clearProperty(k) else System.setProperty(k,v) }
        }
    }
    @Test fun aLateKnownReturnAvoidsAllocatingADescriptorForEveryOldEnd() {
        val flags=mapOf("ucfs.reach.compact" to "true","ucfs.reach.endpoint-pops" to "true",
            "ucfs.gll.prefix-scc" to "false","ucfs.gll.return-terminal-step" to "false",
            "ucfs.gll.grouped-returns" to "false","ucfs.gll.return-lookahead" to "false")
        val old=flags.keys.associateWith { System.getProperty(it) }
        try {
            flags.forEach { (k,v)->System.setProperty(k,v) }
            val a=Nonterminal("A");a.startState=RsmState(a,isStart=true,isFinal=true)
            val call=RsmState(a);val accepted=RsmState(a,isFinal=true)
            a.startState.addEdge(Term("a"),call);call.addEdge(a,accepted)
            val root=Nonterminal("root");root.startState=RsmState(root,isStart=true)
            root.startState.addEdge(a,RsmState(root,isFinal=true))
            val graph=InputGraph<Int,TerminalInputLabel>().apply {
                addStartVertex(0);repeat(64) { addEdge(it,TerminalInputLabel(Term("a")),it+1) }
            }
            val parser=Gll.gll(root.startState,graph,true)
            assertEquals((0..64).mapTo(mutableSetOf()) { 0 to it },
                parser.parse().map { it.inputFrom to it.inputTo }.toSet())
            val caller=parser.ctx.gss.nodes.values.single { it.rsm===a.startState&&it.inputPosition==0 }
            val incoming=Descriptor(0,caller,call,parser.ctx.recognitionEmpty)
            val before=lastId
            parser.handleNonterminalEdge(incoming,accepted,a)
            val allocated=lastId-before
            val nullable=assertNotNull(parser.ctx.descriptors.nextToHandle())
            assertSame(caller,nullable.gssNode);assertSame(accepted,nullable.rsmState)
            assertEquals(0,nullable.inputPosition,"the leaf control has NOT yet accepted the nullable end")
            assertNull(parser.ctx.descriptors.nextToHandle())
            println("CompletionMembership replayDescriptorsAllocated=$allocated")
            assertTrue(allocated<=2,"known final returns must bypass descriptor allocation too")
        } finally {
            old.forEach { (k,v)->if(v==null)System.clearProperty(k) else System.setProperty(k,v) }
        }
    }

}
