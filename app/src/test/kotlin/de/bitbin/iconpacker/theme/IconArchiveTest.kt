package de.bitbin.iconpacker.theme

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class IconArchiveTest {
    private fun archive(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().use { bytes ->
        ZipOutputStream(bytes).use { zip ->
            entries.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(data.toByteArray()); zip.closeEntry()
            }
        }
        bytes.toByteArray()
    }

    @Test fun preservesUncoveredIconsAndUpdatesSelectedIcons() {
        val original = archive("manual.png" to "manual pixels", "matched.png" to "old pixels", "theme_values.xml" to "settings")
        val updated = IconArchive.merge(original, archive("matched.png" to "new pixels", "new.png" to "new app"))
        val entries = IconArchive.entries(updated)
        assertEquals(4, entries.size)
        assertArrayEquals("manual pixels".toByteArray(), entries["manual.png"])
        assertArrayEquals("settings".toByteArray(), entries["theme_values.xml"])
        assertArrayEquals("new pixels".toByteArray(), entries["matched.png"])
        assertArrayEquals("new app".toByteArray(), entries["new.png"])
    }

    @Test fun unchangedSelectionsKeepTheExactOriginalArchive() {
        val original = archive("a.png" to "pixels", "b.png" to "preserve")
        assertArrayEquals(original, IconArchive.merge(original, archive("a.png" to "pixels")))
    }

    @Test fun rejectsEmptyOrInvalidInputBeforeReplacingIcons() {
        for (bad in listOf(byteArrayOf(), "not a zip".toByteArray(), archive())) {
            assertThrows(IllegalArgumentException::class.java) { IconArchive.entries(bad) }
        }
    }

    @Test fun rejectsUnsafeArchivePaths() {
        assertThrows(IllegalArgumentException::class.java) { IconArchive.entries(archive("../icons" to "data")) }
    }
}
