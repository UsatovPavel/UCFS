package parser.storage.sppf

import org.junit.jupiter.api.Test
import org.ucfs.sppf.node.InputRange
import kotlin.test.assertTrue

class InputRangeHashTest {
    @Test
    fun denseVertexPairsDoNotCollapseIntoFewHashBuckets() {
        val hashes = HashSet<Int>()
        for (source in 0 until 512) {
            for (target in 0 until 512) hashes.add(InputRange(source, target).hashCode())
        }
        assertTrue(hashes.size > 250_000, "only ${hashes.size} distinct hashes for 262144 pairs")
    }
}
