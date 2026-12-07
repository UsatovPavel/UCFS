package parser

import org.junit.jupiter.api.Test
import org.ucfs.descriptors.Descriptor
import org.ucfs.descriptors.DescriptorsStorage
import org.ucfs.gss.GssNode
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.sppf.node.getEmptyRange
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

class FullQueuePendingDuplicateTest {
    @Test
    fun dropsDuplicatePendingCallWithEquivalentEmptyPrefix() {
        val state = RsmState(Nonterminal("body"), isStart = true)
        val gss = GssNode(state, 300)
        val earlier = Descriptor(300, gss, state, getEmptyRange())
        val later = earlier.copy(sppfNode = getEmptyRange())
        assertEquals(earlier, later)
        assertNotSame(earlier.sppfNode, later.sppfNode)

        val storage = DescriptorsStorage<Int>()
        storage.add(earlier)
        storage.add(later)
        assertSame(later, storage.nextToHandle())
        storage.addToHandled(later)

        assertNull(storage.nextToHandle())
    }
}
