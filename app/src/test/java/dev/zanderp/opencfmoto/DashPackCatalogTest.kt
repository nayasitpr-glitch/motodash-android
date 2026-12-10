// SPDX-License-Identifier: AGPL-3.0-or-later
package dev.zanderp.opencfmoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class DashPackCatalogTest {
    // MotoDash: ready-made dash designs (assets/dashpacks/catalog.json, scripts/dashpack_catalog.py).

    private fun dir(vararg c: String) = c.map { File(it) }.firstOrNull { it.isDirectory }

    private val assets = dir("src/main/assets", "app/src/main/assets") ?: error("assets not found from ${File(".").absolutePath}")
    private val catalog = DashPackCatalog.parse(File(assets, "dashpacks/catalog.json").readText())

    @Test
    fun catalogueIsPinnedToOurRepo() {
        assertTrue(catalog.base, Regex("https://raw\\.githubusercontent\\.com/nayasitpr-glitch/motodash-android/[0-9a-f]{40}/site/dashpacks/").matches(catalog.base))
        assertTrue(catalog.packs.isNotEmpty())
        assertEquals(catalog.packs.size, catalog.packs.map { it.id }.toSet().size)
    }

    @Test
    fun everyEntryHasNamesAPreviewAndTheRightFile() {
        val site = dir("../site/dashpacks", "site/dashpacks") ?: return fail("site/dashpacks not found")
        for (e in catalog.packs) {
            for (lang in listOf("th", "en")) assertFalse("${e.id} $lang", e.name(lang).isBlank())
            assertTrue("${e.id}: no preview", File(assets, e.preview).isFile)
            val f = File(site, e.file)
            assertEquals("${e.id}: size", e.size, f.length())
            assertEquals("${e.id}: sha256", e.sha256, f.inputStream().use { DashPackCatalog.sha256Hex(it) })
            assertTrue("${e.id}: over the import cap", e.size <= DashPack.MAX_ZIP_BYTES)
            ZipFile(f).use { z ->
                val p = DashPack.parse(z.getInputStream(z.getEntry(DashPack.MANIFEST)).use { String(it.readBytes(), Charsets.UTF_8) })
                assertEquals(e.id, p.id)
                assertEquals("${e.id}: version", p.version, e.version)
                assertEquals("${e.id}: dates", p.window, e.window)
                // My dashboard draws no map: designs built around the projected screen are left out.
                assertTrue("${e.id}: has a map window", p.screen(false) == null)
            }
        }
    }

    @Test
    fun seasonalWindowAndSize() {
        val w = DashPackCatalog.window("12-01", "01-06")
        assertTrue(w.contains(12, 10))
        assertTrue(w.contains(1, 6))
        assertFalse(w.contains(2, 1))
        assertEquals("3.5 MB", DashPackCatalog.sizeText(3_471_357))
    }

    @Test
    fun nameFallsBackToEnglish() {
        val e = catalog.packs.first()
        assertEquals(e.names["en"], e.name("de"))
    }
}
