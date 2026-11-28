package parser.recognition

import org.junit.jupiter.api.Test
import org.ucfs.descriptors.Descriptor
import org.ucfs.gss.GssNode
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import org.ucfs.sppf.node.*
import kotlin.test.*

/** Old-API boundary controls for positive completion membership. */
class CompletionMembershipIntegrationTest {
    private fun <T> mode(body:()->T):T {
        val flags=mapOf("ucfs.reach.compact" to "true","ucfs.reach.endpoint-pops" to "true",
            "ucfs.gll.prefix-scc" to "false","ucfs.gll.grouped-returns" to "false",
            "ucfs.gll.return-terminal-step" to "false","ucfs.gll.return-lookahead" to "false")
        val old=flags.keys.associateWith { System.getProperty(it) }
        try { flags.forEach { (k,v)->System.setProperty(k,v) };return body() }
        finally { old.forEach { (k,v)->if(v==null)System.clearProperty(k) else System.setProperty(k,v) } }
    }
    private fun fixture():Triple<Gll<Int,TerminalInputLabel>,GssNode<Int>,RsmState> {
        val a=Nonterminal("A");a.startState=RsmState(a,isStart=true)
        val accepted=RsmState(a,isFinal=true);a.startState.addEdge(Term("a"),accepted)
        val root=Nonterminal("root");root.startState=RsmState(root,isStart=true)
        root.startState.addEdge(a,RsmState(root,isFinal=true))
        val graph=InputGraph<Int,TerminalInputLabel>().apply {
            addStartVertex(0);addEdge(0,TerminalInputLabel(Term("a")),1)
        }
        val parser=Gll.gll(root.startState,graph,true)
        assertEquals(setOf(0 to 1),parser.parse().map { it.inputFrom to it.inputTo }.toSet())
        return Triple(parser,parser.ctx.gss.nodes.values.single { it.rsm===a.startState },accepted)
    }
    private fun nonempty(caller:GssNode<Int>,state:RsmState)=RangeSppfNode(
        InputRange(0,1),RsmRange(caller.rsm,state),NonterminalType(caller.rsm))

    @Test fun aDifferentPrefixStillEnqueuesEvenWhenTheEmptyPrefixKeyWasHandled()=mode {
        val (parser,caller,state)=fixture()
        val descriptor=Descriptor(1,caller,state,nonempty(caller,state))
        parser.ctx.descriptors.add(descriptor)
        assertSame(descriptor,parser.ctx.descriptors.nextToHandle())
        assertNull(parser.ctx.descriptors.nextToHandle())
    }

    @Test fun handlingANonemptyPrefixCannotClaimTheCorrespondingEmptyKey()=mode {
        val (parser,caller,state)=fixture()
        // Public handler inserts this nonempty key before publishing an accepted endpoint.
        parser.handleDescriptor(Descriptor(2,caller,state,nonempty(caller,state)))
        val empty=Descriptor(2,caller,state,parser.ctx.recognitionEmpty)
        parser.ctx.descriptors.add(empty)
        assertSame(empty,parser.ctx.descriptors.nextToHandle())
        // The public acceptance also enqueues its ordinary parent return.
        val edge = caller.outgoingEdges.single()
        val returned = assertNotNull(parser.ctx.descriptors.nextToHandle())
        assertSame(edge.gssNode, returned.gssNode)
        assertEquals(edge.state, returned.rsmState)
        assertEquals(2, returned.inputPosition)
        assertEquals(parser.ctx.recognitionEmpty, returned.sppfNode)
        assertNull(parser.ctx.descriptors.nextToHandle())
    }

    @Test fun anEqualForeignGssNodeFallsBackToOriginalValueMembership()=mode {
        val (parser,caller,state)=fixture()
        val alias=GssNode(caller.rsm,caller.inputPosition)
        assertNotSame(caller,alias);assertEquals(caller,alias)
        parser.ctx.descriptors.add(Descriptor(1,alias,state,parser.ctx.recognitionEmpty))
        assertNull(parser.ctx.descriptors.nextToHandle(),"original equal key must still suppress the alias")
    }

    @Test fun anUnknownControlOrEndIsNotAHiddenNegativeMembershipAnswer()=mode {
        val (parser,caller,state)=fixture()
        val other=RsmState(state.nonterminal,isFinal=true)
        val newControl=Descriptor(1,caller,other,parser.ctx.recognitionEmpty)
        parser.ctx.descriptors.add(newControl)
        assertSame(newControl,parser.ctx.descriptors.nextToHandle())
        val newEnd=Descriptor(9,caller,state,parser.ctx.recognitionEmpty)
        parser.ctx.descriptors.add(newEnd)
        assertSame(newEnd,parser.ctx.descriptors.nextToHandle())
        assertNull(parser.ctx.descriptors.nextToHandle())
    }
}
