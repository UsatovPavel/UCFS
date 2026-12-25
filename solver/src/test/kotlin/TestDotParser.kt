import org.junit.jupiter.api.Test
import org.ucfs.input.DotParser
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.input.utils.DotWriter
import org.ucfs.rsm.symbol.Term
import java.io.File
import java.nio.file.Path
import kotlin.test.assertEquals

class TestDotParser {
    @Test
    fun escapedLabelsSurviveRoundTrip() {
        val label = """call "foo" at a\b"""
        val graph = InputGraph<Int, TerminalInputLabel>()
        graph.addVertex(0)
        graph.addEdge(0, TerminalInputLabel(Term(label)), 0)
        val parsed = DotParser().parseDot(DotWriter().getDotView(graph))
        assertEquals(label, parsed.getEdges(0).single().label.terminal.toString())
    }

    @Test
    fun unquotedLabelsKeepTheirFirstAndLastCharacters() {
        val graph = DotParser().parseDot("digraph G { 0 -> 1 [label = assign]; }")
        assertEquals("assign", graph.getEdges(0).single().label.terminal.toString())
    }

    @Test
    fun testParser(){
        val testCasesFolder = File(Path.of("src", "test", "resources", "dotParserTest").toUri())
        if (!testCasesFolder.exists()) {
            println("Can't find test case for dotParserTest")
        }
        for (file in testCasesFolder.listFiles()) {
            val originalDot = file.readText()
            val graph: InputGraph<Int, TerminalInputLabel> = DotParser().parseDot(originalDot)
            assertEquals(originalDot, DotWriter().getDotView(graph))
        }
    }


}