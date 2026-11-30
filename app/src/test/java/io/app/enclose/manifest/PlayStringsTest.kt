package io.app.enclose.manifest

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * The strings Google Play serves in place of ours must still fit the arguments
 * the code passes.
 *
 * Play adds language splits of its own to the bundle (`split_config.en.apk`,
 * `split_config.el.apk`, …), built from the strings as they were when they were
 * made. A phone in that language reads those, not `values/`. So changing a
 * string's arguments under the same name breaks exactly those phones: in 1.0.17
 * `coverage_percent` went from `%1$d%%` to `%1$s%%`, Play kept serving `%1$d%%`
 * in English, and opening the coverage breakdown crashed with
 * `IllegalFormatConversionException: d != java.lang.String`.
 *
 * `src/test/resources/play-strings/` holds what Play served to a phone running
 * 1.0.19. A string whose arguments change needs a **new name**; the old name's
 * copies at Play then go unused instead of crashing.
 *
 * To refresh the snapshot from a phone installed from Play:
 * `adb shell pm path io.app.enclose`, pull the `split_config.<language>.apk`
 * files, and dump each with `aapt2 dump resources`.
 */
class PlayStringsTest {

    /** One format argument: its position (1-based) and conversion letter. */
    private data class Arg(val index: Int, val conversion: Char)

    private val specifier = Regex("""%(?:(\d+)\$)?[-#+ 0,(<]*\d*(?:\.\d+)?([a-zA-Z%])""")

    private fun args(text: String): List<Arg> {
        var next = 0
        return specifier.findAll(text).mapNotNull { m ->
            val conversion = m.groupValues[2].single()
            if (conversion == '%' || conversion == 'n') return@mapNotNull null
            val index = m.groupValues[1].toIntOrNull() ?: ++next
            Arg(index, conversion)
        }.toList()
    }

    /** Every string and plural item in [files], as name (or name:quantity) to text. */
    private fun texts(files: List<File>): Map<String, List<String>> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val out = mutableMapOf<String, MutableList<String>>()
        for (file in files) {
            val root = factory.newDocumentBuilder().parse(file).documentElement
            val strings = root.getElementsByTagName("string")
            for (i in 0 until strings.length) {
                val e = strings.item(i) as Element
                out.getOrPut(e.getAttribute("name")) { mutableListOf() } += e.textContent
            }
            val plurals = root.getElementsByTagName("plurals")
            for (i in 0 until plurals.length) {
                val p = plurals.item(i) as Element
                val items = p.getElementsByTagName("item")
                for (j in 0 until items.length) {
                    out.getOrPut(p.getAttribute("name")) { mutableListOf() } += items.item(j).textContent
                }
            }
        }
        return out
    }

    private fun xmlIn(dir: String): List<File> =
        File(dir).listFiles { f -> f.extension == "xml" }.orEmpty().sortedBy { it.name }

    @Test
    fun `strings Play serves take the arguments the code passes`() {
        val ours = texts(xmlIn("src/main/res/values"))
        val served = File("src/test/resources/play-strings").listFiles { f -> f.extension == "xml" }.orEmpty()
        assertTrue("No Play string snapshot found", served.isNotEmpty())

        val broken = mutableListOf<String>()
        for (file in served.sortedBy { it.name }) {
            for ((name, theirs) in texts(listOf(file))) {
                val source = ours[name] ?: continue // a name we no longer use: never read
                // What the code passes in each position, as the source string says.
                val expected = source.flatMap(::args).associate { it.index to it.conversion }
                for (text in theirs) {
                    for (arg in args(text)) {
                        val want = expected[arg.index]
                        // %s takes anything; any other letter must match what's passed.
                        if (arg.conversion != 's' && arg.conversion != 'S' && want != arg.conversion) {
                            broken += "${file.name}: $name has %${arg.index}\$${arg.conversion} " +
                                "(\"$text\"), but the code passes %${arg.index}\$${want ?: "nothing"}"
                        }
                    }
                }
            }
        }
        assertTrue(
            "Strings Play serves that would crash — give the changed string a new name:\n" +
                broken.joinToString("\n"),
            broken.isEmpty(),
        )
    }
}
