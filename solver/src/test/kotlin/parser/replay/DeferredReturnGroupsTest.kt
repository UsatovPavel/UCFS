package parser.replay

import org.junit.jupiter.api.Test
import org.ucfs.gss.GssNode
import org.ucfs.input.InputGraph
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.recognition.DeferredReturnGroups
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import org.ucfs.sppf.node.InputRange
import org.ucfs.sppf.node.NonterminalType
import org.ucfs.sppf.node.RangeSppfNode
import org.ucfs.sppf.node.RsmRange
import kotlin.test.*
import java.util.BitSet

class DeferredReturnGroupsTest {
    private fun nt(name: String) = Nonterminal(name).also { it.startState = RsmState(it, isStart = true) }
    private fun slot(nt: Nonterminal, label: String, target: RsmState) =
        RsmState(nt).also { it.addEdge(Term(label), target) }
    private fun history(child: GssNode<Int>, end: Int) {
        child.popped.add(RangeSppfNode(InputRange(child.inputPosition, end),
            RsmRange(child.rsm, child.rsm), NonterminalType(child.rsm)))
    }
    @Test fun oneFlushEnqueuesOneTargetAcrossManyConvergingCompletions() {
        val a = nt("A"); val b = nt("B"); val child = GssNode(b.startState, 1)
        val caller = GssNode(a.startState, 0); val target = RsmState(a, isFinal = true)
        val input = InputGraph<Int, TerminalInputLabel>()
        repeat(128) { input.addEdge(it + 1, TerminalInputLabel(Term("close")), 999) }
        val deliveries = mutableListOf<Triple<GssNode<Int>, RsmState, Int>>()
        val groups = DeferredReturnGroups(input) { owner, state, end -> deliveries.add(Triple(owner, state, end)) }
        groups.add(child, caller, slot(a, "close", target))
        repeat(128) { groups.popped(child, it + 1) }
        assertTrue(groups.flushOne())
        assertEquals(listOf(Triple(caller, target, 999)), deliveries)
        assertFalse(groups.flushOne())
    }
    @Test fun aLateTerminalReplaysAlreadyStoredCompletionsWithoutAnotherPop() {
        val a = nt("A"); val b = nt("B"); val child = GssNode(b.startState, 1)
        val caller = GssNode(a.startState, 0); val target = RsmState(a, isFinal = true)
        history(child, 1)
        val input = InputGraph<Int, TerminalInputLabel>().apply {
            addEdge(1, TerminalInputLabel(Term("a")), 2); addEdge(1, TerminalInputLabel(Term("b")), 3)
        }
        val outputs = mutableSetOf<Int>()
        val groups = DeferredReturnGroups(input) { _, _, end -> outputs.add(end) }
        groups.add(child, caller, slot(a, "a", target)); assertTrue(groups.flushOne())
        assertEquals(setOf(2), outputs)
        groups.add(child, caller, slot(a, "b", target)); assertTrue(groups.flushOne())
        assertEquals(setOf(2, 3), outputs)
        assertFalse(groups.flushOne())
    }
    @Test fun aLateCompletionReplaysAnExistingTerminalWithoutAnotherRegistration() {
        val a = nt("A"); val b = nt("B"); val child = GssNode(b.startState, 1)
        val caller = GssNode(a.startState, 0); val target = RsmState(a, isFinal = true)
        val input = InputGraph<Int, TerminalInputLabel>().apply {
            addEdge(1, TerminalInputLabel(Term("a")), 2); addEdge(2, TerminalInputLabel(Term("a")), 3)
        }
        val outputs = mutableSetOf<Int>(); val groups = DeferredReturnGroups(input) { _, _, end -> outputs.add(end) }
        groups.add(child, caller, slot(a, "a", target)); groups.popped(child, 1); assertTrue(groups.flushOne())
        assertEquals(setOf(2), outputs)
        groups.popped(child, 2); assertTrue(groups.flushOne())
        assertEquals(setOf(2, 3), outputs)
        groups.popped(child, 2); assertFalse(groups.flushOne())
    }
    @Test fun callersAndDestinationsRemainDistinct() {
        val a = nt("A"); val b = nt("B"); val child = GssNode(b.startState, 1)
        val first = GssNode(a.startState, 0); val second = GssNode(a.startState, 10)
        val d1 = RsmState(a, isFinal = true); val d2 = RsmState(a, isFinal = true)
        val input = InputGraph<Int, TerminalInputLabel>().apply { addEdge(1, TerminalInputLabel(Term("a")), 2) }
        val outputs = mutableSetOf<Triple<Int, RsmState, Int>>()
        val groups = DeferredReturnGroups(input) { owner, state, end -> outputs.add(Triple(owner.inputPosition, state, end)) }
        groups.add(child, first, slot(a, "a", d1)); groups.add(child, second, slot(a, "a", d1))
        groups.add(child, first, slot(a, "a", d2)); groups.popped(child, 1)
        while (groups.flushOne()) { }
        assertEquals(setOf(Triple(0, d1, 2), Triple(10, d1, 2), Triple(0, d2, 2)), outputs)
    }
    @Test fun aLateNumericAliasAddsItsOrdinaryTargetEvenIfTheVirtualSiteWasAlreadyPresent() {
        val a = nt("A"); val b = nt("B"); val child = GssNode(b.startState, 1)
        val caller = GssNode(a.startState, 0); val destination = RsmState(a, isFinal = true)
        val input = CallLoopInputGraph().apply {
            addCallLoops(1, false, BitSet().apply { set(7) })
            addEdge(1, TerminalInputLabel(Term("cp--07")), 2)
        }
        history(child, 1)
        val outputs = mutableSetOf<Int>(); val groups = DeferredReturnGroups(input) { _, _, end -> outputs.add(end) }
        groups.add(child, caller, slot(a, "cp--7", destination)); assertTrue(groups.flushOne())
        assertEquals(setOf(1), outputs)
        groups.add(child, caller, slot(a, "cp--07", destination)); assertTrue(groups.flushOne())
        assertEquals(setOf(1, 2), outputs)
    }
}
