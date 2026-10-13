package com.example.voiceassist.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LearnerTest {

    private val tk = Tokenizer(setOf("我们", "调试", "一下", "好用", "很好", "部署", "服务器"))

    @Test fun homophoneEditBecomesMapping() {
        val r = Learner.learn("热磁好用", "热词好用", tk)
        assertEquals(listOf<Pair<String, String>>("热磁" to "热词"), r)
    }

    @Test fun nearHomophoneEditBecomesMapping() {
        val r = Learner.learn("人名很好", "人民很好", tk)
        assertEquals(listOf<Pair<String, String>>("人名" to "人民"), r)
    }

    @Test fun hanziReplacedByKnownLatinBecomesMapping() {
        val r = Learner.learn("三神很好用", "session很好用", tk, knownWords = setOf("session"))
        assertEquals(listOf<Pair<String, String>>("三神很好用" to "session很好用"), r)
    }

    @Test fun insertionLearnsNothing() {
        // 只插入不改写：不做分词学词，映射为空
        val r = Learner.learn("部署到服务器", "部署到GLM服务器", tk)
        assertTrue(r.isEmpty())
    }

    @Test fun latinReplacementWithoutVocabUsesContext() {
        // 目标词不在词库也信任修改，但保留上下文限制适用范围
        val r = Learner.learn("三神很好用", "session很好用", tk)
        assertEquals(listOf("三神很好用" to "session很好用"), r)
    }

    @Test fun paraphraseIsNotAGlobalWordMapping() {
        // 非同音修改只在原短句中生效，不生成 你好→再见
        val r = Learner.learn("你好好用", "再见好用", tk)
        assertEquals(listOf("你好好用" to "再见好用"), r)
    }

    @Test fun identicalTextIsNoOp() {
        val r = Learner.learn("一样", "一样", tk)
        assertTrue(r.isEmpty())
    }
    @Test fun changedCharacterExpandsToCorrectedWordDespiteDifferentTokenCounts() {
        val tokenizer = Tokenizer(setOf("这个", "功能", "很好用", "功"))
        assertEquals(listOf("功嫩" to "功能"),
            Learner.learn("这个功嫩很好用", "这个功能很好用", tokenizer))
    }

    @Test fun personalWordHelpsBoundaryButIsNotRequired() {
        val tokenizer = Tokenizer(setOf("我们", "使用", "工具"))
        assertEquals(listOf("星合" to "星河"),
            Learner.learn("我们使用星合工具", "我们使用星河工具", tokenizer))
    }

    @Test fun unknownEnglishCorrectionKeepsContextWithoutVocabGate() {
        val r = Learner.learn("三神很好用", "session很好用", tk)
        assertEquals(listOf("三神很好用" to "session很好用"), r)
        assertEquals("session很好用", PinyinCorrector.correct("三神很好用", emptyList(), r).text)
        assertEquals("三神是什么", PinyinCorrector.correct("三神是什么", emptyList(), r).text)
    }

    @Test fun isolatedCharacterIsNeverLearnedGlobally() {
        val tokenizer = Tokenizer(setOf("这个", "功", "能", "很好用"))
        val r = Learner.learn("这个功嫩很好用", "这个功能很好用", tokenizer)
        assertTrue(r.isNotEmpty())
        assertTrue(r.none { it.first == "嫩" })
        assertEquals("这个功能很好用", PinyinCorrector.correct("这个功嫩很好用", emptyList(), r).text)
    }

    @Test fun punctuationPreventsCrossSentenceFallback() {
        val r = Learner.learn("你好，好用", "再见，好用", tk)
        assertTrue(r.isEmpty()) // 没有同句上下文，不建立全局语义替换
    }

    @Test fun multipleEditsAndRepeatedWordsStayAligned() {
        val tokenizer = Tokenizer(setOf("功能", "热词", "这个", "那个"))
        assertEquals(listOf("功嫩" to "功能", "热磁" to "热词"),
            Learner.learn("这个功嫩，那个热磁", "这个功能，那个热词", tokenizer))
    }

    @Test fun pureDeletionAndOversizeInputAreSkipped() {
        assertTrue(Learner.learn("部署新的服务器", "部署服务器", tk).isEmpty())
        assertTrue(Learner.learn("甲".repeat(2100), "乙".repeat(2100), tk).isEmpty())
    }
    @Test fun twoOldTokensCanMapToOneCorrectedWord() {
        val tokenizer = Tokenizer(setOf("这个", "配制", "配置器", "很好用"))
        assertEquals(listOf("配制器" to "配置器"),
            Learner.learn("这个配制器很好用", "这个配置器很好用", tokenizer))
    }

    @Test fun punctuationOnlyIsNotLearning() {
        assertTrue(Learner.learn("你好，好用", "你好。好用", tk).isEmpty())
    }
    @Test fun factualEditIsOnlyAppliedInItsOriginalContext() {
        val tokenizer = Tokenizer(setOf("我们", "周四", "开会"))
        val r = Learner.learn("我们周三开会", "我们周四开会", tokenizer)
        assertEquals(listOf("我们周三开会" to "我们周四开会"), r)
        assertEquals("周三休息", PinyinCorrector.correct("周三休息", emptyList(), r).text)
    }

    @Test fun insertionsBeforeCorrectionDoNotShiftSourceCoordinates() {
        val tokenizer = Tokenizer(setOf("这个", "功能", "很好用", "确实"))
        val r = Learner.learn("这个功嫩很好用", "确实这个功能很好用", tokenizer)
        assertTrue(r.contains("功嫩" to "功能"))
    }

    @Test fun repeatedCorrectWordDoesNotStealEditedOccurrence() {
        val tokenizer = Tokenizer(setOf("功能", "这个", "那个"))
        assertEquals(listOf("功嫩" to "功能"),
            Learner.learn("这个功能，那个功嫩", "这个功能，那个功能", tokenizer))
    }

    @Test fun unrelatedBareReplacementDoesNotCreateAnUnscopedRule() {
        assertTrue(Learner.learn("你好", "再见", tk).isEmpty())
        assertTrue(Learner.learn("三神", "session", tk).isEmpty())
    }
    @Test fun correctionAdjacentToInsertionKeepsContextRatherThanGuessing() {
        val tokenizer = Tokenizer(setOf("这个", "功能", "很好用", "确实"))
        val r = Learner.learn("这个功嫩很好用", "这个功能确实很好用", tokenizer)
        assertEquals(listOf("这个功嫩很好用" to "这个功能确实很好用"), r)
    }
}
