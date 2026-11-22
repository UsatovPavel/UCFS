package grammar

import org.junit.jupiter.api.Test
import org.ucfs.grammar.combinator.regexp.*
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import org.ucfs.grammar.combinator.regexp.firstDerivatives
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BulkDerivativesTest {
    private class Key(val id: Int) {
        override fun hashCode() = id
        override fun equals(other: Any?): Boolean { comparisons++; return other is Key && id == other.id }
        override fun toString() = "t$id"
        companion object { var comparisons = 0L }
    }

    private fun check(expression: Regexp) {
        val symbols = expression.getFirstSymbols()
        val expected = symbols.associateWith { expression.derive(it) }
        assertEquals(expected, expression.firstDerivatives(), expression.toString())
    }

    @Test
    fun matchesScalarDerivativeStructureOnNullableAndRepeatedPrefixes() {
        val a=Term("a"); val b=Term("b"); val c=Term("c")
        listOf<Regexp>(Empty,Epsilon,a, a or b, (a*b) or (a*c),
            (Epsilon or a)*b, Many(a or (b*c)), Many(Epsilon),
            Concat(Empty,a), Concat(a,Empty), Many(Concat(a,Empty)),
            ((Epsilon or a)*Many(b)) or (a*Many(b)),
            (a or (b or c)) or ((a or b)*c)).forEach(::check)
    }

    @Test
    fun honorsUnknownSymbolAndNtSubclassOverrides() {
        val a=Term("a"); val b=Term("b")
        val wildcard=object:DerivedSymbol {
            override fun derive(symbol: DerivedSymbol): Regexp = Epsilon
            override fun acceptEpsilon() = true
        }
        val customNt=object:Nt() {
            override fun derive(symbol: DerivedSymbol): Regexp = if (symbol==b) a else Empty
            override fun acceptEpsilon() = true
        }
        check((wildcard*a) or b)
        check((customNt*a) or b)
    }

    @Test
    fun doesNotForceNullableOverridesWhereScalarDerivativeNeverReadsThem() {
        val symbol=object:DerivedSymbol {
            override fun acceptEpsilon():Boolean = error("nullable override was not requested")
        }
        check(Alternative(Term("a"),symbol))
        check(Concat(Alternative(Epsilon,symbol),Term("b")))
    }

    @Test
    fun doesNotDeriveAnUnneededTailOfANonnullableHead() {
        val tail=object:DerivedSymbol {
            override fun derive(symbol: DerivedSymbol): Regexp = error("unneeded tail was derived")
        }
        check(Concat(Term("a"),tail))
    }

    @Test
    fun sharedExpressionOccurrencesDoNotShareMutableDerivativeMaps() {
        val shared=Term("a") or Term("b")
        val expression=(shared*Term("c")) or (shared*Term("d"))
        val before=expression.toString()
        check(expression); check(expression)
        assertEquals(before,expression.toString())
    }

    @Test
    fun matchesScalarOnRandomExpressionTrees() {
        val rnd=Random(91)
        fun expression(depth:Int):Regexp {
            if (depth==0) return listOf<Regexp>(Epsilon,Empty,Term("a"),Term("b"),Term("c")).random(rnd)
            return when(rnd.nextInt(4)) {
                0 -> expression(0)
                1 -> Alternative(expression(depth-1),expression(depth-1))
                2 -> Concat(expression(depth-1),expression(depth-1))
                else -> Many(expression(depth-1))
            }
        }
        repeat(100) { check(expression(4)) }
    }

    @Test
    fun handlesDeepLeftAndRightAlternativeTreesWithoutRecursiveDerivativeWalks() {
        val count=20_000
        for (leftDeep in listOf(false,true)) {
            var expression:Regexp=Term(0)
            for (id in 1 until count) {
                expression=if(leftDeep) Alternative(expression,Term(id)) else Alternative(Term(id),expression)
            }
            val derivatives=expression.firstDerivatives()
            assertEquals(count,derivatives.size)
            for (id in listOf(0,count/2,count-1)) assertEquals(Epsilon,derivatives[Term(id)])
        }
    }

    private fun wide(size:Int):Regexp = (0 until size).map { Term(Key(it)) as Regexp }
        .reduce { left,right -> Alternative(left,right) }

    @Test
    fun avoidsQuadraticLiteralEqualityWorkForWideAlternatives() {
        val count=512; val expression=wide(count);val symbols=expression.getFirstSymbols()
        Key.comparisons=0
        val expected=symbols.associateWith { expression.derive(it) }
        val scalar=Key.comparisons
        Key.comparisons=0
        val actual=expression.firstDerivatives()
        val batched=Key.comparisons
        assertEquals(expected,actual)
        assertTrue(scalar > count.toLong()*count/2,"scalar control=$scalar")
        assertTrue(batched < count*20L,"quadratic batch comparisons=$batched scalar=$scalar")
        println("BulkDerivativeCost symbols=$count scalarEquals=$scalar batchEquals=$batched")
    }

    @Test
    fun rsmBuilderUsesTheEnabledBulkPathAndPreservesOrderedStates() {
        val expression=wide(128)
        val property="ucfs.rsm.bulk-derivatives";val previous=System.getProperty(property)
        fun build(enabled:Boolean):Pair<List<String>,Long> {
            System.setProperty(property,enabled.toString());Key.comparisons=0
            val nt=Nonterminal("S");val start=RsmState(nt,isStart=true)
            nt.startState=start;start.buildRsmBox(expression)
            val cost=Key.comparisons
            val seen=mutableSetOf<RsmState>();val pending=ArrayDeque<RsmState>();pending.add(start)
            val signature=mutableListOf<String>()
            while(pending.isNotEmpty()) {
                val q=pending.removeFirst();if(!seen.add(q))continue
                signature.add("${q.id}:${q.isFinal}")
                for(e in q.outgoingEdges) {signature.add("${q.id}:${e.symbol}:${e.destinationState.id}");pending.add(e.destinationState)}
            }
            return signature to cost
        }
        try {
            val old=build(false);val candidate=build(true)
            assertEquals(old.first,candidate.first)
            assertTrue(candidate.second < old.second/4,"ignored bulk path: scalar=${old.second} candidate=${candidate.second}")
        } finally {if(previous==null)System.clearProperty(property) else System.setProperty(property,previous)}
    }
}
