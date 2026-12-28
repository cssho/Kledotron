package io.github.cssho.kledotron.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LicensesTest {
    private val items = licensesFromJson(File("src/main/assets/licenses.json").readText())

    @Test
    fun everyItemHasItsFullText() {
        assertEquals("KLEDOTRON", items.first().name)
        assertTrue(items.all { it.name.isNotBlank() && it.license.isNotBlank() && it.lines.any(String::isNotBlank) })
        val own = items.first().lines
        assertTrue(own.any { "GNU GENERAL PUBLIC LICENSE" in it })
        assertTrue(own.any { "Google Play services client libraries" in it })
    }

    /** ライブラリを足した時に、一覧の作り直しを忘れない。 */
    @Test
    fun directDependenciesAreListed() {
        val names = items.map { it.name }.toSet()
        val crates = listOf("engine-core", "engine-android").flatMap { crate ->
            File("../rust/$crate/Cargo.toml").readText().substringAfter("dependencies]").substringBefore("\n[").lines()
                .filter { "=" in it && "path" !in it }.map { it.substringBefore("=").trim() }
        }
        assertTrue(crates.isNotEmpty())
        assertEquals(emptyList<String>(), crates - names)
    }
}
