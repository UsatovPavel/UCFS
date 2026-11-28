package parser.storage.descriptor

import org.junit.jupiter.api.Test
import org.ucfs.descriptors.Descriptor
import org.ucfs.gss.GssNode
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.sppf.node.getEmptyRange
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DescriptorKeyHashTest {
    @Test
    fun emptyPrefixControlKeysDoNotCollapseOnIntegerGrids() {
        val nt=Nonterminal("N");val entry=RsmState(nt,isStart=true);nt.startState=entry
        val slot=RsmState(nt);val empty=getEmptyRange<Int>();val hashes=HashSet<Int>()
        val size=256
        for(from in 0 until size) {
            val gss=GssNode(entry,from)
            for(to in 0 until size) {
                val descriptor=Descriptor(to,gss,slot,empty)
                assertEquals(descriptor,descriptor.copy())
                assertEquals(descriptor.hashCode(),descriptor.copy().hashCode())
                hashes.add(descriptor.hashCode())
            }
        }
        assertTrue(hashes.size>size*size*0.95,"structured keys=${size*size} distinctHashes=${hashes.size}")
        println("DescriptorEmptyHash keys=${size*size} distinctHashes=${hashes.size}")
    }
}
