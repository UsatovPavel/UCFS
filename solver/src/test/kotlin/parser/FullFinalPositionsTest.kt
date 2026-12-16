package parser

import org.junit.jupiter.api.Test
import org.ucfs.descriptors.Descriptor
import org.ucfs.descriptors.DescriptorsStorage
import org.ucfs.gss.GssNode
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.sppf.node.*
import kotlin.test.assertNull
import kotlin.test.assertSame

class FullFinalPositionsTest {
    @Test
    fun separatesEndsPrefixesAndPhysicalContinuations() {
        val state = RsmState(Nonterminal("A"), isFinal = true)
        val stack = GssNode(state, 0)
        val queue = DescriptorsStorage<Int>()
        val empty = Descriptor(0, stack, state, getEmptyRange())
        val range = VariadicSppfNode(InputRange(0, 0), RsmRange(state, state), Range)
        val epsilon = empty.copy(sppfNode = range)
        val otherEnd = empty.copy(inputPosition = 1)
        for (d in listOf(empty, epsilon, otherEnd)) {
            queue.add(d)
            queue.add(d)
            assertSame(d, queue.nextToHandle())
            queue.addToHandled(d)
            assertNull(queue.nextToHandle())
        }
        for (d in listOf(empty, epsilon, otherEnd)) queue.add(d)
        assertNull(queue.nextToHandle())
        for (d in listOf(empty.copy(gssNode = stack.copy()), empty.copy(rsmState = state.copy()))) {
            queue.add(d)
            assertSame(d, queue.nextToHandle())
        }
    }
}
