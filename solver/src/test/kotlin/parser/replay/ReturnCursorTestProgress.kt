package parser.replay

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.assertTrue

/** Observe the installed policy without adding fields to the public Summary ABI. */
internal object ReturnCursorTestProgress {
    fun <T> expect(enabled: Boolean, block: () -> T): T {
        val property = "ucfs.gll.progress"
        val oldProperty = System.getProperty(property)
        val oldError = System.err
        val bytes = ByteArrayOutputStream()
        val capture = PrintStream(bytes)
        try {
            System.setProperty(property, "true")
            System.setErr(capture)
            val result = block()
            capture.flush()
            val records = bytes.toString("UTF-8").lineSequence()
                .filter { it.startsWith("#UCFS-GLL-position-scc:") }.toList()
            assertTrue(records.isNotEmpty(), "installed-policy record missing")
            assertTrue(records.all { it.contains("return_cursors_enabled=$enabled;") }, records.toString())
            return result
        } finally {
            System.setErr(oldError)
            if (oldProperty == null) System.clearProperty(property) else System.setProperty(property, oldProperty)
            capture.flush(); oldError.print(bytes.toString("UTF-8")); capture.close()
        }
    }
}
