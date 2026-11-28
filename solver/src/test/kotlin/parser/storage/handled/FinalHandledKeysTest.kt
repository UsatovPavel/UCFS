package parser.storage.handled

import org.junit.jupiter.api.Test
import org.ucfs.descriptors.FinalHandledKeys
import org.ucfs.gss.GssNode
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import kotlin.test.*

/** New API controls, uncompiled until the unchanged-core cost gate finishes. */
class FinalHandledKeysTest {
    private fun controls(): Pair<RsmState,RsmState> {
        val nt=Nonterminal("generic-final-keys")
        return RsmState(nt,isStart=true) to RsmState(nt,isFinal=true)
    }
    @Test fun unknownLookupDoesNotPublishAKey() {
        val (entry,leaf)=controls();val node=GssNode(entry,0)
        val keys=FinalHandledKeys<Int>()
        repeat(1024) { assertFalse(keys.contains(node,leaf,it)) }
        assertEquals(0L,keys.size);assertEquals(0L,keys.rowCount)
        assertTrue(keys.add(node,leaf,3))
        assertTrue(keys.contains(node,leaf,3));assertFalse(keys.contains(node,leaf,4))
        assertEquals(1L,keys.size);assertEquals(1L,keys.rowCount)
    }
    @Test fun valueEqualOwnersAndControlsShareLogicalMembership() {
        val (entry,leaf)=controls()
        val node=GssNode(entry,0)
        val ownerAlias=GssNode(entry.copy(),0)
        val controlAlias=leaf.copy()
        assertEquals(node,ownerAlias);assertNotSame(node,ownerAlias)
        assertEquals(leaf,controlAlias);assertNotSame(leaf,controlAlias)
        val keys=FinalHandledKeys<Int>()
        assertTrue(keys.add(node,leaf,1))
        assertTrue(keys.contains(ownerAlias,controlAlias,1))
        assertFalse(keys.add(ownerAlias,controlAlias,1))
        assertEquals(1L,keys.size);assertEquals(1L,keys.rowCount)
        val different=leaf.copy(isFinal=false)
        assertFalse(keys.contains(ownerAlias,different,1))
        assertTrue(keys.add(ownerAlias,different,1))
        assertEquals(2L,keys.size);assertEquals(2L,keys.rowCount)
    }
    private class Collision(val number:Int) {
        override fun hashCode()=0
        override fun equals(other:Any?)=other is Collision && number==other.number
    }
    @Test fun nullableAndCollidingEndpointAliasesStayExactThroughGrowth() {
        val (entry,leaf)=controls();val node=GssNode<Collision?>(entry,null)
        val keys=FinalHandledKeys<Collision?>()
        assertTrue(keys.add(node,leaf,null))
        repeat(1024) { assertTrue(keys.add(node,leaf,Collision(it))) }
        assertTrue(keys.contains(GssNode(entry,null),leaf,null))
        repeat(1024) {
            assertTrue(keys.contains(GssNode(entry,null),leaf.copy(),Collision(it)))
            assertFalse(keys.add(node,leaf,Collision(it)))
        }
        assertFalse(keys.contains(node,leaf,Collision(-1)))
        assertEquals(1025L,keys.size);assertEquals(1L,keys.rowCount)
    }
    @Test fun manyOwnersAndSeveralControlsDoNotMixTheirEndpointRows() {
        val (entry,leaf)=controls();val other=RsmState(entry.nonterminal,isFinal=true)
        val keys=FinalHandledKeys<Int>()
        repeat(512) { owner ->
            assertTrue(keys.add(GssNode(entry,owner),leaf,owner))
            assertTrue(keys.add(GssNode(entry,owner),other,-owner-1))
        }
        repeat(512) { owner ->
            assertTrue(keys.contains(GssNode(entry,owner),leaf,owner))
            assertFalse(keys.contains(GssNode(entry,owner),leaf,-owner-1))
            assertTrue(keys.contains(GssNode(entry,owner),other,-owner-1))
            assertFalse(keys.contains(GssNode(entry,owner),other,owner))
        }
        assertEquals(1024L,keys.size);assertEquals(1024L,keys.rowCount)
        assertFalse(FinalHandledKeys<Int>().contains(GssNode(entry,0),leaf,0))
    }
}
