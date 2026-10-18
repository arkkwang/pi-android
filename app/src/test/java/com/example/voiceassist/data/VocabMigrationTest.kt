package com.example.voiceassist.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** 旧 vocab.txt → 热词/手动映射 的迁移解析规则。 */
class VocabMigrationTest {

    @Test fun splitsWordsAndMappings() {
        val (words, mappings) = VocabMigration.parse(
            listOf("jieba 分词", "喜诗食语", "热磁=热词", "改特哈勃＝GitHub", "# 注释", "", "=空", "错写=")
        )
        assertEquals(listOf("jieba 分词", "喜诗食语"), words)
        assertEquals(listOf<Pair<String, String>>("热磁" to "热词", "改特哈勃" to "GitHub"), mappings)
    }
}
