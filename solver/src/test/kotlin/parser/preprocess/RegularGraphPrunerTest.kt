package parser.preprocess

import org.junit.jupiter.api.Test
import org.ucfs.parser.preprocess.*
import kotlin.test.*

class RegularGraphPrunerTest {
    private fun automaton() = FiniteAutomaton(4, 5, 0, 9L, arrayOf(
        intArrayOf(0, 1, 2, -1, -1), intArrayOf(1, 1, 2, 3, -1),
        intArrayOf(2, 1, 2, -1, 3), intArrayOf(3, 1, 2, 3, 3)))
    private fun graph(n: Int, vararg arcs: Triple<Int, Int, Int>, loops: LongArray = LongArray(n)) =
        ProjectedGraph(n, arcs.map { it.first }.toIntArray(), arcs.map { it.second }.toIntArray(),
            arcs.map { it.third }.toIntArray(), loops)

    @Test
    fun rejectsADeadMismatchBranchWithoutDroppingTheBalancedPath() {
        val g = graph(4, Triple(0, 1, 1), Triple(1, 2, 3), Triple(0, 3, 1), Triple(3, 2, 4))
        val result = RegularGraphPruner.prune(g, automaton(), setOf(0), setOf(2))
        assertEquals(listOf(true, true, false, false), (0 until 4).map(result::keepsEdge))
        assertEquals(3, result.stats.activeVertices)
        assertEquals(2, result.stats.keptEdges)
    }

    @Test
    fun symbolicIdentityLoopsReachAFixedPointAtBothEnds() {
        val loops = longArrayOf((1L shl 1) or (1L shl 2), 0, 1L shl 3)
        val result = RegularGraphPruner.prune(graph(3, Triple(0, 1, 0), Triple(1, 2, 0), loops = loops),
            automaton(), setOf(0), setOf(2))
        assertTrue(result.keepsEdge(0))
        assertTrue(result.keepsEdge(1))
        assertEquals(loops[0], result.keptLoopSymbols(0))
        assertEquals(loops[2], result.keptLoopSymbols(2))
        assertTrue(result.configurations(2) and (1L shl 3) != 0L)
    }

    @Test
    fun emptyQueriesAndEpsilonEndpointsDoNotInventContributingEdges() {
        val g = graph(2, Triple(0, 1, 1))
        val empty = RegularGraphPruner.prune(g, automaton(), emptySet(), setOf(1))
        assertFalse(empty.keepsEdge(0))
        assertEquals(0, empty.stats.activeVertices)
        val epsilon = RegularGraphPruner.prune(g, automaton(), setOf(0), setOf(0))
        assertFalse(epsilon.keepsEdge(0))
        assertEquals(1L, epsilon.configurations(0))
    }

    @Test
    fun cyclicRelevantGraphHasNoDepthCutoffOrVertexExpansion() {
        val n = 1000
        val from = IntArray(n) { it }
        val to = IntArray(n) { (it + 1) % n }
        val result = RegularGraphPruner.prune(ProjectedGraph(n, from, to, IntArray(n)), automaton(), setOf(0), setOf(n - 1))
        assertEquals(n, result.stats.activeVertices)
        assertEquals(n, result.stats.keptEdges)
        assertEquals(n.toLong(), result.stats.forwardConfigurations)
    }

    @Test
    fun constructorsDefendTheirInputArraysFromCallerMutation() {
        val from = intArrayOf(0)
        val to = intArrayOf(1)
        val labels = intArrayOf(0)
        val loops = LongArray(2)
        val g = ProjectedGraph(2, from, to, labels, loops)
        from[0] = 99
        to[0] = 99
        labels[0] = 99
        loops[0] = Long.MAX_VALUE
        assertTrue(RegularGraphPruner.prune(g, automaton(), setOf(0), setOf(1)).keepsEdge(0))
    }

    @Test
    fun invalidSymbolsDomainsAndEndpointsAreRejected() {
        assertFailsWith<IllegalArgumentException> { graph(1, Triple(0, 2, 0)) }
        assertFailsWith<IllegalArgumentException> { RegularGraphPruner.prune(graph(1, Triple(0, 0, 9)), automaton(), setOf(0), setOf(0)) }
        assertFailsWith<IllegalArgumentException> { RegularGraphPruner.prune(graph(1, loops = longArrayOf(1L shl 9)), automaton(), setOf(0), setOf(0)) }
        assertFailsWith<IllegalArgumentException> { RegularGraphPruner.prune(graph(1), automaton(), setOf(1), setOf(0)) }
        assertFailsWith<IllegalArgumentException> { FiniteAutomaton(64, 1, 0, 1L, Array(64) { intArrayOf(0) }) }
    }

    @Test
    fun fullWidthBitMasksRetainStateAndSymbol62() {
        val table = Array(63) { IntArray(63) { -1 } }
        table[0][62] = 62
        table[62][62] = 62
        val dfa = FiniteAutomaton(63, 63, 0, 1L shl 62, table)
        val g = graph(1, loops = longArrayOf(1L shl 62))
        val result = RegularGraphPruner.prune(g, dfa, setOf(0), setOf(0))
        assertEquals((1L shl 62) or 1L, result.configurations(0))
        assertEquals(1L shl 62, result.keptLoopSymbols(0))
    }
}
