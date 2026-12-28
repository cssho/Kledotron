package io.github.cssho.kledotron

import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageTest {
    @Test
    fun tagsWithRegionsAreUnderstood() {
        assertEquals(Language.JAPANESE, Language.of("ja"))
        assertEquals(Language.JAPANESE, Language.of("ja-JP"))
        assertEquals(Language.ENGLISH, Language.of("en-US"))
    }

    @Test
    fun otherTagsFollowTheSystem() {
        for (tag in listOf(null, "", "fr", "fr-JA")) assertEquals(Language.SYSTEM, Language.of(tag))
    }
}
