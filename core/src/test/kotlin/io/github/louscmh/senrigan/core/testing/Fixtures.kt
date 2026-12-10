package io.github.louscmh.senrigan.core.testing

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Test dictionaries live as plain folders under src/test/resources/dicts/ (readable diffs)
 * and are zipped on demand, so the importer is exercised on a real zip.
 */
object Fixtures {
    const val MINI_JMDICT = "mini-jmdict"
    const val MINI_JITENDEX = "mini-jitendex"

    fun dictionaryDir(name: String): File {
        val url = Fixtures::class.java.getResource("/dicts/$name/index.json") ?: error("No fixture dictionary $name")
        return File(url.toURI()).parentFile
    }

    /** Zips fixture [name] into [outDir], optionally rewriting index.json (e.g. to bump the revision). */
    fun zip(name: String, outDir: File, indexTransform: (String) -> String = { it }): File {
        val dir = dictionaryDir(name)
        val out = File(outDir, "$name-${System.nanoTime()}.zip")
        ZipOutputStream(out.outputStream()).use { zip ->
            dir.listFiles()!!.filter { it.isFile }.sortedBy { it.name }.forEach { f ->
                zip.putNextEntry(ZipEntry(f.name))
                val bytes = if (f.name == "index.json") indexTransform(f.readText()).toByteArray() else Files.readAllBytes(f.toPath())
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out
    }
}
