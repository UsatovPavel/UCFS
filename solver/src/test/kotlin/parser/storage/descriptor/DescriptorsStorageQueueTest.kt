package parser.storage.descriptor

import org.junit.jupiter.api.Test
import org.ucfs.descriptors.Descriptor
import org.ucfs.descriptors.DescriptorsStorage
import org.ucfs.gss.GssNode
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.sppf.node.getEmptyRange
import kotlin.test.assertNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class DescriptorsStorageQueueTest {
    @Test
    fun queuedDuplicateIsSkippedAfterFirstHandlingInBothStorageModes() {
        for (compact in listOf(false, true)) {
            val state = RsmState(Nonterminal("S"), isStart = true)
            val gss = GssNode(state, 0)
            val descriptor = Descriptor(1, gss, state, getEmptyRange<Int>())
            val duplicate = descriptor.copy()
            val storage = DescriptorsStorage<Int>(compact)

            storage.add(descriptor)
            storage.add(duplicate)
            assertNotSame(descriptor, duplicate)
            assertSame(duplicate, storage.nextToHandle())
            storage.addToHandled(duplicate)
            assertNull(storage.nextToHandle())
        }
    }

    @Test
    fun pendingDescriptorsStayLifoInBothStorageModes() {
        for (compact in listOf(false, true)) {
            val state = RsmState(Nonterminal("S"), isStart = true)
            val gss = GssNode(state, 0)
            val empty = getEmptyRange<Int>()
            val first = Descriptor(1, gss, state, empty)
            val second = Descriptor(2, gss, state, empty)
            val third = Descriptor(3, gss, state, empty)
            val storage = DescriptorsStorage<Int>(compact)

            storage.add(first)
            storage.add(second)
            storage.add(third)
            assertSame(third, storage.nextToHandle())
            storage.addToHandled(third)
            storage.add(third)
            assertSame(second, storage.nextToHandle())
            assertSame(first, storage.nextToHandle())
            assertNull(storage.nextToHandle())
        }
    }
}
