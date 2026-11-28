package parser.probes

import org.junit.jupiter.api.Test
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import org.ucfs.sppf.SppfStorage
import org.ucfs.sppf.StateProbeLimitReached
import org.ucfs.sppf.node.InputRange
import org.ucfs.sppf.node.RsmRange
import kotlin.test.assertContains
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class ReachabilityStateProbeTest {
    @Test
    fun countsOnlyNewCanonicalRangesAndReportsRsmStates() {
        val nt = Nonterminal("probe")
        val start = RsmState(nt, isStart = true)
        val end = RsmState(nt, isFinal = true)
        val storage = SppfStorage<Int>(reachabilityOnly = true, probeLimit = 2)
        val first = storage.addNode(InputRange(1, 2), RsmRange(start, end), Term("a"))
        assertSame(first, storage.addNode(InputRange(1, 2), RsmRange(start, end), Term("a")))
        val stopped = assertFailsWith<StateProbeLimitReached> {
            storage.addNode(InputRange(2, 3), RsmRange(start, end), Term("a"))
        }
        assertContains(stopped.message.orEmpty(), "state-probe total=2")
        assertContains(stopped.message.orEmpty(), start.id)
        assertContains(stopped.message.orEmpty(), end.id)
        assertContains(stopped.message.orEmpty(), "start=true")
        assertContains(stopped.message.orEmpty(), "final=true")
        assertContains(stopped.message.orEmpty(), "typeTop=[")
        assertContains(stopped.message.orEmpty(), "inputFromDistinct=2")
    }
}
