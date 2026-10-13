package com.example.voiceassist.data

import org.junit.Assert.assertEquals
import org.junit.Test

class VocabStoreTest {

    @Test fun wordsFilterCommentsAndMappings() {
        val lines = listOf("# 注释", "热词", "热磁=热词", "", "  小屏  ")
        assertEquals(listOf("热词", "小屏"), VocabStore.words(lines))
    }

    @Test fun explicitMappingsParseHalfAndFullWidth() {
        val maps = VocabStore.explicitMappings(listOf("热磁=热词", "改特哈勃＝GitHub", "热词", "# a=b"))
        assertEquals(listOf<Pair<String, String>>("热磁" to "热词", "改特哈勃" to "GitHub"), maps)
    }

    @Test fun explicitMappingsDropBlankSides() {
        assertEquals(emptyList<Pair<String, String>>(), VocabStore.explicitMappings(listOf("=热词", "热磁=", "=")))
    }
}
