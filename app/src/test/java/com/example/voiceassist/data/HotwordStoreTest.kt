package com.example.voiceassist.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** 热词串组装：热词 + 映射词条并入、去重、过滤与截断。 */
class HotwordStoreTest {

    @Test fun joinsInPriorityOrderAndDedupes() {
        val joined = HotwordStore.joinHotwords(
            hotwords = listOf("jieba 分词", "Pi AGENT"),
            mappingRights = listOf("PI AGENT", "SESSION", "词条"),
            cap = 200,
        )
        assertEquals("jieba 分词,Pi AGENT,PI AGENT,SESSION,词条", joined)
    }

    @Test fun filtersSentenceSizedAndPunctuatedEntries() {
        // 整句长度的串（旧版学习器会学出整句映射）或含句读的串会污染解码 context
        val joined = HotwordStore.joinHotwords(
            hotwords = listOf(" 例如说我们现在需要考虑 AGENT 以及 jieba之类的东西", "张三", "你好。再见"),
            mappingRights = emptyList(),
            cap = 200,
        )
        assertEquals("张三", joined)
    }

    @Test fun singleCharEntryIsUsableButCapLimitsTotal() {
        assertEquals("龙", HotwordStore.joinHotwords(listOf("龙"), emptyList(), 200))
        assertEquals(3, HotwordStore.joinHotwords((1..30).map { "热词$it" }, emptyList(), 3).split(",").size)
    }

    @Test fun emptySourcesGiveEmptyString() {
        assertEquals("", HotwordStore.joinHotwords(emptyList(), emptyList(), 200))
    }
}
