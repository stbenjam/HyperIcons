package de.bitbin.iconpacker.theme

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Keep existing icons for apps which the selected pack cannot supply. */
internal object IconArchive {
    private const val MAX_BYTES = 64 * 1024 * 1024

    fun entries(bytes: ByteArray): LinkedHashMap<String, ByteArray> {
        require(bytes.size <= MAX_BYTES) { "Icon archive is too large" }
        val entries = linkedMapOf<String, ByteArray>()
        var total = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(entries.size < 10000) { "Too many icon entries" }
                require(!entry.name.startsWith('/') && entry.name.split('/').none { it == ".." }) {
                    "Invalid icon entry"
                }
                if (!entry.isDirectory) {
                    require(!entries.containsKey(entry.name)) { "Duplicate icon entry: ${entry.name}" }
                    val buffer = ByteArray(8192)
                    val data = ByteArrayOutputStream()
                    while (true) {
                        val count = zip.read(buffer)
                        if (count == -1) break
                        total += count
                        require(total <= MAX_BYTES) { "Expanded icon archive is too large" }
                        data.write(buffer, 0, count)
                    }
                    entries[entry.name] = data.toByteArray()
                }
                zip.closeEntry()
            }
        }
        require(entries.isNotEmpty()) { "The icon archive is empty or invalid" }
        return entries
    }

    fun merge(current: ByteArray, incoming: ByteArray): ByteArray {
        val original = entries(current)
        val updates = entries(incoming)
        if (updates.all { (name, data) -> original[name]?.contentEquals(data) == true }) return current
        original.putAll(updates)
        require(original.values.sumOf { it.size.toLong() } <= MAX_BYTES) { "Merged icons are too large" }
        return ByteArrayOutputStream().use { buffer ->
            ZipOutputStream(buffer).use { zip ->
                original.forEach { (name, data) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(data)
                    zip.closeEntry()
                }
            }
            buffer.toByteArray()
        }
    }

    fun sha256(bytes: ByteArray): String = digest("SHA-256", bytes)
    fun sha1(bytes: ByteArray): String = digest("SHA-1", bytes)
    private fun digest(algorithm: String, bytes: ByteArray) =
        MessageDigest.getInstance(algorithm).digest(bytes).joinToString("") { "%02x".format(it) }
}
