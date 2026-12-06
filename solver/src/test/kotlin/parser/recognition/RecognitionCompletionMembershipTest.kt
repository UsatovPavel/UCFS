package parser.recognition

import org.junit.jupiter.api.Test
import org.ucfs.gss.GssNode
import org.ucfs.parser.recognition.RecognitionCompletions
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import kotlin.test.*

/** Future API controls. Keep outside Gradle until the old-API cost RED is observed. */
class RecognitionCompletionMembershipTest {
    private fun entry():RsmState {
        val a=Nonterminal("A");a.startState=RsmState(a,isStart=true,isFinal=true)
        a.startState.addEdge(Term("a"),a.startState)
        return a.startState
    }
    @Test fun ordinaryRecordDoesNotInventAnAcceptingControl() {
        val root=entry();val leaf=RsmState(root.nonterminal,isFinal=true)
        val node=GssNode(root,0);val cache=RecognitionCompletions<Int>()
        assertTrue(cache.record(node,1))
        assertFalse(cache.wasAcceptedAt(node,leaf,1))
        assertEquals(1L,cache.endpointCount)
    }
    @Test fun earlierNonleafCompletionsStayUnknownUntilThatLeafActuallyAccepts() {
        val root=entry();val leaf=RsmState(root.nonterminal,isFinal=true)
        val node=GssNode(root,0);val cache=RecognitionCompletions<Int>()
        assertTrue(cache.recordAccepted(node,0,root))
        assertTrue(cache.recordAccepted(node,1,root))
        assertTrue(cache.recordAccepted(node,2,leaf))
        assertFalse(cache.wasAcceptedAt(node,leaf,0))
        assertFalse(cache.wasAcceptedAt(node,leaf,1))
        assertTrue(cache.wasAcceptedAt(node,leaf,2))
        assertFalse(cache.recordAccepted(node,1,leaf),"cache update must not invent a new pop")
        assertTrue(cache.wasAcceptedAt(node,leaf,1))
        assertFalse(cache.wasAcceptedAt(node,leaf,0))
        assertEquals(3L,cache.endpointCount)
    }
    @Test fun laterAcceptanceElsewhereDoesNotEraseAnAlreadyProvenLeafKey() {
        val root=entry();val leaf=RsmState(root.nonterminal,isFinal=true)
        val other=RsmState(root.nonterminal,isFinal=true)
        val node=GssNode(root,0);val cache=RecognitionCompletions<Int>()
        assertTrue(cache.recordAccepted(node,1,leaf))
        assertFalse(cache.recordAccepted(node,1,other))
        assertFalse(cache.recordAccepted(node,1,root))
        assertTrue(cache.wasAcceptedAt(node,leaf,1))
        assertFalse(cache.wasAcceptedAt(node,other,1),"one chosen control is only a positive cache")
        assertTrue(cache.recordAccepted(node,2,other))
        assertFalse(cache.wasAcceptedAt(node,leaf,2))
        assertFalse(cache.wasAcceptedAt(node,leaf,999))
    }
    @Test fun aFinalControlWithOutgoingEdgesIsNotTheSelectedLeaf() {
        val root=entry();val node=GssNode(root,0);val cache=RecognitionCompletions<Int>()
        assertTrue(cache.recordAccepted(node,1,root))
        assertFalse(cache.wasAcceptedAt(node,root,1))
        val leaf=RsmState(root.nonterminal,isFinal=true)
        assertTrue(cache.recordAccepted(node,2,leaf))
        assertFalse(cache.wasAcceptedAt(node,leaf,1))
        assertTrue(cache.wasAcceptedAt(node,leaf,2))
    }
    private class Collision(val n:Int) {
        override fun hashCode()=0
        override fun equals(other:Any?)=other is Collision && other.n==n
    }
    @Test fun nullableCollisionAliasesAndForeignPhysicalGssOwnersRemainExact() {
        val root=entry();val leaf=RsmState(root.nonterminal,isFinal=true)
        val node=GssNode<Collision?>(root,null);val foreign=GssNode<Collision?>(root,null)
        assertEquals(node,foreign);assertNotSame(node,foreign)
        val cache=RecognitionCompletions<Collision?>()
        assertTrue(cache.recordAccepted(node,null,root))
        repeat(512) { assertTrue(cache.recordAccepted(node,Collision(it),if(it%2==0)leaf else root)) }
        repeat(512) { assertEquals(it%2==0,cache.wasAcceptedAt(node,leaf,Collision(it))) }
        assertFalse(cache.wasAcceptedAt(node,leaf,null))
        assertFalse(cache.recordAccepted(node,null,leaf))
        assertTrue(cache.wasAcceptedAt(node,leaf,null))
        repeat(512) { assertFalse(cache.recordAccepted(node,Collision(it),leaf)) }
        repeat(512) { assertTrue(cache.wasAcceptedAt(node,leaf,Collision(it))) }
        assertFalse(cache.wasAcceptedAt(foreign,leaf,Collision(0)))
        assertTrue(cache.recordAccepted(foreign,Collision(0),leaf))
        assertTrue(cache.wasAcceptedAt(foreign,leaf,Collision(0)))
        assertEquals(514L,cache.endpointCount)
        val ends=HashSet<Collision?>();cache.forEach(node,ends::add)
        assertEquals(513,ends.size);assertTrue(null in ends)
    }
    @Test fun equalControlAliasesRespectExistingDescriptorValueEquality() {
        val root=entry();val first=RsmState(root.nonterminal,isFinal=true,numId=99)
        val alias=RsmState(root.nonterminal,isFinal=true,numId=99)
        val node=GssNode(root,0);val cache=RecognitionCompletions<Int>()
        assertEquals(first,alias);assertNotSame(first,alias)
        assertTrue(cache.recordAccepted(node,1,first))
        assertTrue(cache.wasAcceptedAt(node,alias,1))
    }
    @Test fun legacyRecordAfterSelectionDoesNotClaimItsUnknownControl() {
        val root=entry();val leaf=RsmState(root.nonterminal,isFinal=true)
        val node=GssNode(root,0);val cache=RecognitionCompletions<Int>()
        cache.recordAccepted(node,1,leaf)
        assertTrue(cache.record(node,2))
        assertFalse(cache.wasAcceptedAt(node,leaf,2))
        assertFalse(cache.recordAccepted(node,2,leaf))
        assertTrue(cache.wasAcceptedAt(node,leaf,2))
    }

    @Test fun globalExceptionPressureDisablesOnlyOptionalMetadataAndKeepsAllPops() {
        val root=entry();val leaf=RsmState(root.nonterminal,isFinal=true)
        val first=GssNode(root,0);val second=GssNode(root,10)
        val cache=RecognitionCompletions<Int>(maxCachedExceptions=1,maxRowExceptions=4)
        cache.recordAccepted(first,0,root);cache.recordAccepted(first,1,leaf)
        assertTrue(cache.wasAcceptedAt(first,leaf,1));assertEquals(1L,cache.cachedExceptionCount)
        cache.recordAccepted(second,10,root);cache.recordAccepted(second,11,leaf)
        assertFalse(cache.wasAcceptedAt(second,leaf,11),"no room for another exception row")
        assertEquals(1L,cache.cachedExceptionCount)
        cache.recordAccepted(first,2,root)
        assertFalse(cache.wasAcceptedAt(first,leaf,1),"disabled cache must fall back even on older keys")
        assertEquals(0L,cache.cachedExceptionCount)
        assertEquals(5L,cache.endpointCount)
        val firstEnds=HashSet<Int>();cache.forEach(first,firstEnds::add)
        val secondEnds=HashSet<Int>();cache.forEach(second,secondEnds::add)
        assertEquals(setOf(0,1,2),firstEnds);assertEquals(setOf(10,11),secondEnds)
    }

    @Test fun tooManyEarlierNonleafEndsDoNotGetCopiedPastThePerRowBound() {
        val root=entry();val leaf=RsmState(root.nonterminal,isFinal=true)
        val node=GssNode(root,0)
        val cache=RecognitionCompletions<Int>(maxCachedExceptions=100,maxRowExceptions=1)
        repeat(8) { cache.recordAccepted(node,it,root) }
        cache.recordAccepted(node,8,leaf)
        assertFalse(cache.wasAcceptedAt(node,leaf,8))
        assertEquals(0L,cache.cachedExceptionCount)
        assertEquals(9L,cache.endpointCount)
        val ends=HashSet<Int>();cache.forEach(node,ends::add)
        assertEquals((0..8).toSet(),ends)
    }

    @Test fun zeroMetadataCapacityRetainsLeafOnlyPositivesAndRejectsNegativeLimits() {
        val root=entry();val leaf=RsmState(root.nonterminal,isFinal=true)
        val node=GssNode(root,0)
        val cache=RecognitionCompletions<Int>(maxCachedExceptions=0,maxRowExceptions=0)
        cache.recordAccepted(node,1,leaf)
        assertTrue(cache.wasAcceptedAt(node,leaf,1))
        cache.recordAccepted(node,2,root)
        assertFalse(cache.wasAcceptedAt(node,leaf,1));assertEquals(0L,cache.cachedExceptionCount)
        assertEquals(2L,cache.endpointCount)
        assertFailsWith<IllegalArgumentException> { RecognitionCompletions<Int>(maxCachedExceptions=-1) }
        assertFailsWith<IllegalArgumentException> { RecognitionCompletions<Int>(maxRowExceptions=-1) }
    }
    @Test fun defaultMetadataPolicyCanCoverTheObservedFiveThousandNullableEntries() {
        val root=entry();val leaf=RsmState(root.nonterminal,isFinal=true)
        val node=GssNode(root,0);val cache=RecognitionCompletions<Int>()
        repeat(5032) { cache.recordAccepted(node,it,root) }
        cache.recordAccepted(node,6000,leaf)
        assertTrue(cache.wasAcceptedAt(node,leaf,6000))
        assertEquals(5032L,cache.cachedExceptionCount)
        assertFalse(cache.recordAccepted(node,0,leaf))
        assertTrue(cache.wasAcceptedAt(node,leaf,0))
        assertEquals(5031L,cache.cachedExceptionCount)
    }

}
