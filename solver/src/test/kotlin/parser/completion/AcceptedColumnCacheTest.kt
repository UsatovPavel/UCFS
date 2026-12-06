package parser.completion

import org.junit.jupiter.api.Test
import org.ucfs.parser.recognition.AcceptedColumnCache
import kotlin.test.*

class AcceptedColumnCacheTest {
    private class Key(val value:Int,var onHash:(()->Unit)?=null,var onEquals:(()->Unit)?=null) {
        override fun hashCode():Int { onHash?.invoke(); return 7 }
        override fun equals(other:Any?):Boolean { onEquals?.invoke(); return other is Key && value==other.value }
    }
    @Test fun exactKeysAndOwnerIdsSurviveForcedHashCollisions() {
        val cache=AcceptedColumnCache(columnCount=1,ownerSlots=4)
        val control=Key(99)
        val a=cache.column(Key(1),control)!!
        val version=a.version
        a.remember(1,version)
        assertTrue(a.contains(1,version));assertFalse(a.contains(2,version))
        val same=cache.column(Key(1),Key(99))!!
        assertSame(a,same);assertTrue(same.contains(1,same.version))
        val b=cache.column(Key(2),control)!!
        assertFalse(b.contains(1,b.version));assertFalse(a.contains(1,version))
        a.remember(2,version)
        assertFalse(b.contains(2,b.version),"stale positive must not poison a replacement key")
    }
    @Test fun ownerReplacementNeverCreatesAnotherOwnersProof() {
        val c=AcceptedColumnCache(columnCount=1,ownerSlots=4).column(Key(1),Key(2))!!
        val v=c.version
        for(id in 1..100)c.remember(id,v)
        for(id in 101..200)assertFalse(c.contains(id,v))
        assertFalse(c.contains(0,v));assertFalse(c.contains(-1,v))
        c.remember(Int.MAX_VALUE,v);assertTrue(c.contains(Int.MAX_VALUE,v))
    }
    @Test fun generationWrapClearsOldTagsAndRejectsOldVersion() {
        val cache=AcceptedColumnCache(columnCount=1,ownerSlots=4,maxGeneration=2)
        val first=cache.column(Key(1),Key(0))!!
        val old=first.version;first.remember(1,old)
        cache.column(Key(2),Key(0))!!.let { it.remember(2,it.version) }
        val third=cache.column(Key(3),Key(0))!!
        assertFalse(third.contains(1,third.version));assertFalse(third.contains(2,third.version))
        third.remember(3,old)
        assertFalse(third.contains(3,third.version),"epoch reuse must not revive an old handle")
        third.remember(3,third.version);assertTrue(third.contains(3,third.version))
    }
    @Test fun versionExhaustionFallsBackWithoutReusingProofs() {
        val cache=AcceptedColumnCache(columnCount=1,ownerSlots=4,maxVersion=2)
        val c=cache.column(Key(1),Key(0))!!;val v=c.version;c.remember(1,v)
        cache.column(Key(2),Key(0))!!
        assertNull(cache.column(Key(3),Key(0)))
        assertFalse(c.contains(1,v));c.remember(2,v)
        assertNull(cache.column(Key(1),Key(0)))
    }
    @Test fun reentrantHashCannotChangeAColumnWhileItsKeyIsResolved() {
        val cache=AcceptedColumnCache(columnCount=1,ownerSlots=4)
        var entered=false
        val key=Key(1,onHash={entered=true;assertNull(cache.column(Key(2),Key(0)))})
        val c=cache.column(key,Key(0))!!
        assertTrue(entered);c.remember(1,c.version)
        assertFalse(c.contains(2,c.version))
    }
    @Test fun reentrantEqualityCannotPoisonAnEqualAlias() {
        val cache=AcceptedColumnCache(columnCount=1,ownerSlots=4)
        val control=Key(0);val key=Key(1)
        val c=cache.column(key,control)!!;c.remember(1,c.version)
        var entered=false
        key.onEquals={entered=true;assertNull(cache.column(Key(2),control))}
        val alias=cache.column(Key(1),control)!!
        assertTrue(entered);assertSame(c,alias);assertTrue(alias.contains(1,alias.version))
    }
    @Test fun keyExceptionPropagatesAndReleasesResolutionGuard() {
        val cache=AcceptedColumnCache(columnCount=1,ownerSlots=4)
        val sentinel=IllegalStateException("column sentinel")
        val key=Key(1,onHash={throw sentinel})
        assertSame(sentinel,assertFailsWith<IllegalStateException>{cache.column(key,Key(0))})
        val c=cache.column(Key(2),Key(0))!!;c.remember(1,c.version)
        assertTrue(c.contains(1,c.version))
    }
}
