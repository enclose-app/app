package io.app.enclose.manifest

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * What Android may copy off the phone (ENC-PRIV-002). Walk history is location
 * history, and the template these files started as backed up everything, so
 * the rules are pinned here: a later edit has to change a test as well.
 *
 * Unit tests run from the module directory, so the resources are read straight
 * from source.
 */
class BackupRulesTest {

    private fun rules(name: String): Element {
        val factory = DocumentBuilderFactory.newInstance().apply {
            // Nothing to fetch, and an XML parser should never be the thing that does.
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        return factory.newDocumentBuilder().parse(File("src/main/res/xml/$name")).documentElement
    }

    private fun Element.children(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    /** Each `include` or `exclude` under [section] as "domain:path". */
    private fun Element.rule(tag: String): Set<String> =
        children(tag).map { "${it.getAttribute("domain")}:${it.getAttribute("path")}" }.toSet()

    private val expectedIncludes = setOf("database:.", "sharedpref:.")
    private val expectedExcludes = setOf(
        "database:enclose-demo.db",
        "database:enclose-demo.db-wal",
        "database:enclose-demo.db-shm",
        "sharedpref:enclose_demo.xml",
    )

    @Test
    fun `cloud backup keeps claims and settings, and only when encrypted`() {
        val cloud = rules("data_extraction_rules.xml").children("cloud-backup").single()

        assertEquals("true", cloud.getAttribute("disableIfNoEncryptionCapabilities"))
        assertEquals(expectedIncludes, cloud.rule("include"))
        assertEquals(expectedExcludes, cloud.rule("exclude"))
    }

    @Test
    fun `device transfer keeps the same and nothing more`() {
        val transfer = rules("data_extraction_rules.xml").children("device-transfer").single()

        assertEquals(expectedIncludes, transfer.rule("include"))
        assertEquals(expectedExcludes, transfer.rule("exclude"))
    }

    @Test
    fun `no files are copied - city outlines and offline tiles download again`() {
        val all = rules("data_extraction_rules.xml").rule("include") + rules("backup_rules.xml").rule("include")

        assertTrue(all.none { it.startsWith("file:") || it.startsWith("root:") || it.startsWith("external:") })
    }

    @Test
    fun `the pre-31 rules say the same, behind client-side encryption`() {
        val legacy = rules("backup_rules.xml")

        assertEquals(expectedIncludes, legacy.rule("include"))
        assertEquals(expectedExcludes, legacy.rule("exclude"))
        assertTrue(legacy.children("include").all { it.getAttribute("requireFlags") == "clientSideEncryption" })
    }
}
