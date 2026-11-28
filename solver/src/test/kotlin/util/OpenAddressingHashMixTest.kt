package util

import org.junit.jupiter.api.Test
import org.ucfs.descriptors.OpenAddressingInterner
import kotlin.test.*

class OpenAddressingHashMixTest {
    private class Key(val number:Int) {
        override fun hashCode()=number*65537
        override fun equals(other:Any?):Boolean {
            equalities++
            return other is Key && number==other.number
        }
        companion object {var equalities=0L}
    }
    @Test fun distinctCorrelatedHashesDoNotCollapseIntoOneProbeCluster() {
        val count=4096
        val values=(0 until count).map(::Key)
        assertEquals(count,values.map { it.hashCode() }.toSet().size)
        val table=OpenAddressingInterner<Key>()
        Key.equalities=0
        values.forEach { assertTrue(table.add(it)) }
        val insertionComparisons=Key.equalities
        Key.equalities=0
        repeat(count) { assertTrue(table.contains(Key(it))) }
        assertFalse(table.contains(Key(count+1)))
        val lookupComparisons=Key.equalities
        assertEquals(count,table.size)
        val actual=HashSet<Int>();table.forEach { assertTrue(actual.add(it.number)) }
        assertEquals((0 until count).toSet(),actual)
        repeat(count) { assertSame(values[it],table.intern(Key(it))) }
        println("CorrelatedHash insertEqualities=$insertionComparisons lookupEqualities=$lookupComparisons")
        assertTrue(insertionComparisons<=count*64L)
        assertTrue(lookupComparisons<=count*32L)
    }

    private class SignedKey(val number:Int, val hash:Int) {
        override fun hashCode()=hash
        override fun equals(other:Any?)=other is SignedKey && number==other.number
    }
    @Test fun signedExtremesAndTrueCollisionsKeepCanonicalObjectsAcrossGrowth() {
        val hashes=intArrayOf(0,-1,Int.MIN_VALUE,Int.MAX_VALUE)
        val values=(0 until 1024).map { SignedKey(it,hashes[it%hashes.size]) }
        val table=OpenAddressingInterner<SignedKey>()
        values.forEach { assertSame(it,table.intern(it)) }
        values.forEach { assertSame(it,table.intern(SignedKey(it.number,it.hash))) }
        assertFalse(table.contains(SignedKey(1024,Int.MIN_VALUE)))
        val actual=HashSet<Int>()
        table.forEach { assertTrue(actual.add(it.number)) }
        assertEquals((0 until 1024).toSet(),actual)
        assertEquals(values.size,table.size)
    }
}
