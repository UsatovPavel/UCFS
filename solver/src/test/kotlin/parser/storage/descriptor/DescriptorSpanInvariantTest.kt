package parser.storage.descriptor

import org.junit.jupiter.api.Test
import org.ucfs.descriptors.Descriptor
import org.ucfs.descriptors.DescriptorsStorage
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import org.ucfs.sppf.node.EmptyType
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@Suppress("UNCHECKED_CAST")
internal fun handledDescriptorsForProbe(storage:DescriptorsStorage<Int>):List<Descriptor<Int>> {
    val field=DescriptorsStorage::class.java.getDeclaredField("handledDescriptors").apply { isAccessible=true }
    val ordinary=field.get(storage) as? Collection<Descriptor<Int>>
    if(ordinary!=null)return ordinary.toList()
    val compactField=DescriptorsStorage::class.java.getDeclaredField("compactHandledDescriptors").apply { isAccessible=true }
    val compact=compactField.get(storage)
    val slots=compact.javaClass.getDeclaredField("slots").apply { isAccessible=true }.get(compact) as Array<*>
    return slots.filterNotNull().map { it as Descriptor<Int> }
}


/** Scientific falsification probe on the existing GLL, before changing representation. */
class DescriptorSpanInvariantTest {
    private fun grammar(recursive:Boolean):RsmState {
        val nt=Nonterminal("S")
        nt.startState=RsmState(nt,isStart=true,isFinal=recursive)
        val first=RsmState(nt);val next=RsmState(nt);val end=RsmState(nt,isFinal=true)
        if(recursive) {
            nt.startState.addEdge(Term("a"),first);first.addEdge(nt,next);next.addEdge(Term("b"),end)
        } else {
            nt.startState.addEdge(nt,first);first.addEdge(nt,end)
            nt.startState.addEdge(Term("a"),next);next.addEdge(nt,end)
            nt.startState.addEdge(Term("b"),end)
        }
        val wrapper=Nonterminal("start");wrapper.startState=RsmState(wrapper,isStart=true)
        wrapper.startState.addEdge(nt,RsmState(wrapper,isFinal=true));return wrapper.startState
    }

    @Test
    fun prefixSpanIsDeterminedByGssEntryCurrentStateAndPosition() {
        val property="ucfs.reach.compact"; val previous=System.getProperty(property)
        try {
        System.setProperty(property,"false")
        val random=Random(97);var examined=0
        repeat(30) {case ->
            val input=InputGraph<Int,TerminalInputLabel>();(0..3).forEach(input::addStartVertex)
            repeat(14) {input.addEdge(random.nextInt(4),TerminalInputLabel(Term(if(random.nextBoolean())"a" else "b")),random.nextInt(4))}
            for(reach in listOf(false,true)) {
                val parser=Gll.gll(grammar(case%2==0),input,reach);parser.parse()
                for(descriptor in handledDescriptorsForProbe(parser.ctx.descriptors)) {
                    val range=descriptor.sppfNode
                    if(range.type is EmptyType)continue
                    examined++
                    assertEquals(descriptor.gssNode.inputPosition,range.inputFrom,"case=$case from")
                    assertEquals(descriptor.inputPosition,range.inputTo,"case=$case to")
                    assertEquals(descriptor.gssNode.rsm,range.rsmFrom,"case=$case rsmFrom")
                    assertEquals(descriptor.rsmState,range.rsmTo,"case=$case rsmTo")
                }
            }
        }
        assertTrue(examined>1000,"nontrivial coverage=$examined")
        println("DescriptorSpanInvariant examined=$examined violations=0")
        } finally {if(previous==null)System.clearProperty(property) else System.setProperty(property,previous)}
    }
}
