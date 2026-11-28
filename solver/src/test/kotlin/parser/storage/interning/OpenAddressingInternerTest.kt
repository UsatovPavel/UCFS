package parser.storage.interning

import org.junit.jupiter.api.Test
import org.ucfs.descriptors.OpenAddressingInterner
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class OpenAddressingInternerTest {
    private data class Key(val id: Int) {
        override fun hashCode(): Int = id % 7
    }

    @Test
    fun collisionsAndGrowthKeepCanonicalValues() {
        val table = OpenAddressingInterner<Key>(4)
        val keys = (0 until 10_000).map(::Key)
        for (key in keys) assertSame(key, table.intern(key))
        assertEquals(keys.size, table.size)
        for (key in keys) {
            assertSame(key, table.intern(Key(key.id)))
            assertTrue(table.contains(Key(key.id)))
            assertFalse(table.add(Key(key.id)))
        }
        assertFalse(table.contains(Key(10_001)))
        assertTrue(table.add(Key(10_001)))
        assertEquals(10_001, table.size)
    }

    @Test
    fun matchesHashSetAcrossRandomOperations() {
        val table = OpenAddressingInterner<Key>()
        val reference = HashSet<Key>()
        val random = Random(42)
        repeat(20_000) {
            val key = Key(random.nextInt(15_000))
            assertEquals(reference.contains(key), table.contains(key))
            assertEquals(reference.add(key), table.add(key))
        }
        assertEquals(reference.size, table.size)
        for (key in reference) assertTrue(table.contains(key))
    }
}
