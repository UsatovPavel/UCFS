package parser.completion

import org.junit.jupiter.api.Test
import org.ucfs.gss.GssNode
import org.ucfs.parser.recognition.RecognitionCompletions
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import kotlin.test.*

class AcceptedColumnMembershipTest {
    private class End(val n:Int,var onSecondHash:(()->Unit)?=null) {
        private var hashes=0
        override fun hashCode():Int { hashes++;if(hashes==2)onSecondHash?.invoke();return 7 }
        override fun equals(other:Any?):Boolean=other is End && n==other.n
    }
    @Test fun collisionAndNullMatrixMatchesLiteralSelectedControlProofs() {
        val nt=Nonterminal("column-matrix");nt.startState=RsmState(nt,isStart=true)
        val a=RsmState(nt,isFinal=true);val b=RsmState(nt,isFinal=true)
        val nodes=(0 until 32).map { GssNode<End?>(nt.startState,End(it+100)) }
        val ends=(0 until 8).map< Int,End?> { End(it) }+listOf(null)
        val cache=RecognitionCompletions<End?>(enableColumns=true)
        for((i,node) in nodes.withIndex()) {
            val selected=if(i%2==0)a else b
            cache.recordAccepted(node,End(999),selected)
            for((j,end)in ends.withIndex()) {
                if((i+j)%3==0)cache.recordAccepted(node,end,selected) else cache.record(node,end)
            }
        }
        repeat(6) {
            for((i,node)in nodes.withIndex())for((j,end)in ends.withIndex())for(control in listOf(a,b)) {
                val selected=if(i%2==0)a else b
                val alias=end?.let { End(it.n) }
                assertEquals(control==selected && (i+j)%3==0,cache.wasAcceptedAt(node,control.copy(),alias))
            }
        }
        assertFalse(cache.wasAcceptedAt(nodes.first().copy(),a,null),"equal foreign physical owner stays unknown")
    }
    @Test fun disabledRowCannotUseAnOlderPositiveColumn() {
        val nt=Nonterminal("column-disable");val entry=RsmState(nt,isStart=true)
        val leaf=RsmState(nt,isFinal=true);val node=GssNode(entry,0)
        val cache=RecognitionCompletions<Int>(maxCachedExceptions=0,maxRowExceptions=0,enableColumns=true)
        cache.recordAccepted(node,1,leaf)
        repeat(5){assertTrue(cache.wasAcceptedAt(node,leaf,1))}
        assertTrue(cache.acceptedColumnHits>0)
        cache.record(node,2)
        assertFalse(cache.wasAcceptedAt(node,leaf,1));assertFalse(cache.wasAcceptedAt(node,leaf,2))
        assertEquals(1L,cache.disabledCacheRows)
    }
    @Test fun ownerOrdinalBudgetFallsBackWithoutSharingOverflowIds() {
        val nt=Nonterminal("column-owner-budget");val entry=RsmState(nt,isStart=true)
        val leaf=RsmState(nt,isFinal=true)
        val nodes=(0..3).map { GssNode(entry,it) }
        val cache=RecognitionCompletions<Int>(enableColumns=true,maxCacheableOwners=2)
        for((i,node)in nodes.withIndex())cache.recordAccepted(node,i,leaf)
        repeat(10) {for(i in 2..3)assertTrue(cache.wasAcceptedAt(nodes[i],leaf,i))}
        assertEquals(0L,cache.acceptedColumnHits)
        repeat(10) {for(i in 0..1)assertTrue(cache.wasAcceptedAt(nodes[i],leaf,i))}
        assertTrue(cache.acceptedColumnHits>0)
        for((i,node)in nodes.withIndex())for(j in 0..3)assertEquals(i==j,cache.wasAcceptedAt(node,leaf,j))
    }
    @Test fun rowHashReentryCannotStoreAProofUnderTheReplacementEnd() {
        val nt=Nonterminal("column-row-reentry");val entry=RsmState(nt,isStart=true)
        val leaf=RsmState(nt,isFinal=true);val node=GssNode(entry,End(-1))
        val cache=RecognitionCompletions<End>(enableColumns=true)
        cache.recordAccepted(node,End(1),leaf)
        val missing=End(2)
        val query=End(1,onSecondHash={assertFalse(cache.wasAcceptedAt(node,leaf,missing))})
        assertTrue(cache.wasAcceptedAt(node,leaf,query))
        repeat(4){assertFalse(cache.wasAcceptedAt(node,leaf,missing))}
        assertTrue(cache.wasAcceptedAt(node,leaf,End(1)))
    }
    @Test fun unknownAndDisabledContextsDoNotReceiveAnotherContextsColumns() {
        val nt=Nonterminal("column-context");val entry=RsmState(nt,isStart=true)
        val leaf=RsmState(nt,isFinal=true);val node=GssNode<Int?>(entry,null)
        val first=RecognitionCompletions<Int?>(enableColumns=true)
        first.recordAccepted(node,null,leaf)
        repeat(10){assertTrue(first.wasAcceptedAt(node,leaf,null))}
        assertTrue(first.acceptedColumnHits>0)
        val second=RecognitionCompletions<Int?>(enableColumns=true)
        assertFalse(second.wasAcceptedAt(node,leaf,null))
        val disabled=RecognitionCompletions<Int?>(enableColumns=false)
        disabled.recordAccepted(node,null,leaf)
        repeat(10){assertTrue(disabled.wasAcceptedAt(node,leaf,null))}
        assertEquals(0L,disabled.acceptedColumnHits)
    }

    @Test fun reentrantKeyHashCannotProveAnUnacceptedEndAfterRowDisables() {
        for(enabled in listOf(false,true)) {
            val nt=Nonterminal("column-disable-reentry-$enabled")
            val entry=RsmState(nt,isStart=true)
            val leaf=RsmState(nt,isFinal=true)
            val node=GssNode(entry,End(-1))
            val cache=RecognitionCompletions<End>(maxRowExceptions=2,enableColumns=enabled)
            cache.recordAccepted(node,End(0),leaf)
            cache.record(node,End(1));cache.record(node,End(2))
            val query=End(3,onSecondHash={cache.record(node,End(3))})
            query.hashCode() // Trigger the one-shot callback in the next hash invocation.
            val answer=cache.wasAcceptedAt(node,leaf,query)
            assertEquals(4L,cache.endpointCount);assertEquals(1L,cache.disabledCacheRows)
            println("ColumnKeyReentry enabled=$enabled accepted=$answer disabled=${cache.disabledCacheRows}")
            assertFalse(answer,"unaccepted end gained a proof after disable; enabled=$enabled")
        }
    }


    @Test fun reentrantRowHashCannotProveAnExceptionEndAfterDisable() {
        class E(val n:Int,var fire:(()->Unit)?=null) {
            private var hashes=0
            override fun hashCode():Int {hashes++;if(hashes==2)fire?.invoke();return 0}
            override fun equals(other:Any?):Boolean=other is E && n==other.n
        }
        for(enabled in listOf(false,true)) {
            val nt=Nonterminal("column-row-disable-$enabled")
            val entry=RsmState(nt,isStart=true);val leaf=RsmState(nt,isFinal=true)
            val node=GssNode(entry,E(-1))
            val cache=RecognitionCompletions<E>(maxRowExceptions=2,enableColumns=enabled)
            cache.recordAccepted(node,E(0),leaf)
            cache.record(node,E(1));cache.record(node,E(2))
            val query=E(1,fire={cache.record(node,E(3))})
            val answer=cache.wasAcceptedAt(node,leaf,query)
            assertEquals(4L,cache.endpointCount);assertEquals(1L,cache.disabledCacheRows)
            println("ColumnRowDisable enabled=$enabled accepted=$answer")
            assertFalse(answer,"exception end gained proof during row probe; enabled=$enabled")
        }
    }

}
