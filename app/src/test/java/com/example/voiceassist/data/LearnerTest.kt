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
        val r = Learner.learn("三神好用", "session好用", tk, knownWords = setOf("session"))
        assertEquals(listOf<Pair<String, String>>("三神" to "session"), r)
    }

    @Test fun insertionLearnsNothing() {
        // 只插入不改写：不做分词学词，映射为空
        val r = Learner.learn("部署到服务器", "部署到GLM服务器", tk)
        assertTrue(r.isEmpty())
    }

    @Test fun latinReplacementLearnsWordMappingEvenWithoutVocab() {
        // 拉丁新词与误识别串无音对应，同音不作为词级学习门槛（整词替换即学）
        val r = Learner.learn("三神好用", "session好用", tk)
        assertEquals(listOf("三神" to "session"), r)
    }

    @Test fun wholeWordRewriteIsLearnedAsWordMapping() {
        // B 取舍：编辑即纠错，整词改写也学词级映射（设置页可删）
        val r = Learner.learn("你好好用", "再见好用", tk)
        assertEquals(listOf("你好" to "再见"), r)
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

    @Test fun unknownEnglishCorrectionGeneralizesAcrossContexts() {
        val r = Learner.learn("三神好用", "session好用", tk)
        assertEquals(listOf("三神" to "session"), r)
        assertEquals("session好用", PinyinCorrector.correct("三神好用", emptyList(), r).text)
        assertEquals("session是什么", PinyinCorrector.correct("三神是什么", emptyList(), r).text)
    }

    @Test fun isolatedCharacterIsNeverLearnedGlobally() {
        val tokenizer = Tokenizer(setOf("这个", "功", "能", "很好用"))
        val r = Learner.learn("这个功嫩很好用", "这个功能很好用", tokenizer)
        assertTrue(r.isNotEmpty())
        assertTrue(r.none { it.first == "嫩" })
        assertEquals("这个功能很好用", PinyinCorrector.correct("这个功嫩很好用", emptyList(), r).text)
    }

    @Test fun punctuationDoesNotBlockWordMapping() {
        // 词级映射不依赖同句上下文证据，标点隔断只影响已废弃的整句兜底
        val r = Learner.learn("你好，好用", "再见，好用", tk)
        assertEquals(listOf("你好" to "再见"), r)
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
    @Test fun factualEditBecomesWordMapping() {
        val tokenizer = Tokenizer(setOf("我们", "周四", "开会"))
        val r = Learner.learn("我们周三开会", "我们周四开会", tokenizer)
        assertEquals(listOf("周三" to "周四"), r)
        assertEquals("周四休息", PinyinCorrector.correct("周三休息", emptyList(), r).text)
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

    @Test fun bareReplacementLearnsWordMapping() {
        // 整文就是一次替换：词元边界即证据，不再要求上下文
        assertEquals(listOf("你好" to "再见"), Learner.learn("你好", "再见", tk))
        assertEquals(listOf("三神" to "session"), Learner.learn("三神", "session", tk))
    }
    @Test fun correctionAdjacentToInsertionExcludesInsertedWord() {
        // 纠错与相邻插入合并进同一替换区时，分词对账识别出「确实」是纯插入并排除，
        // 只学纠正词本身：功嫩→功能，而不是 功嫩→功能确实
        val tokenizer = Tokenizer(setOf("这个", "功能", "很好用", "确实"))
        val r = Learner.learn("这个功嫩很好用", "这个功能确实很好用", tokenizer)
        assertEquals(listOf("功嫩" to "功能"), r)
    }

    @Test fun oovRunCorrectionIsTrimmedToTheChangedWord() {
        // OOV 连续单字 run 会把改动扩成“伪词”：裁掉相同边缘字后，同音判定落在改动词上
        val tokenizer = Tokenizer(setOf("一声"))
        val r = Learner.learn("我跟张炜说了一声", "我跟张伟说了一声", tokenizer)
        assertEquals(listOf("张炜" to "张伟"), r)
        // 学到的映射不再锁在原句里，换个句子也能纠正
        assertEquals("张伟在吗", PinyinCorrector.correct("张炜在吗", emptyList(), r).text)
    }

    @Test fun trimmedMappingGeneralizesAcrossContexts() {
        val tokenizer = Tokenizer(setOf("服务器"))
        val r = Learner.learn("把项目布暑到服务器", "把项目部署到服务器", tokenizer)
        assertEquals(listOf("布暑" to "部署"), r)
        assertEquals("部署生产环境", PinyinCorrector.correct("布暑生产环境", emptyList(), r).text)
    }

    @Test fun longOovRunHomophoneStillLearnsTheChangedCore() {
        // 词典全未命中时整句是 OOV run，同音判定曾因超长失败退化为整句映射；
        // 差异核心不足 2 字时优先带词头（修浩→修好，而不是 浩了→好了）
        val r = Learner.learn("我们马上把这个东西修浩了", "我们马上把这个东西修好了", Tokenizer(setOf()))
        assertEquals(listOf("修浩" to "修好"), r)
        assertEquals("把东西修好了", PinyinCorrector.correct("把东西修浩了", emptyList(), r).text)
    }

    @Test fun dictWordEdgesAreNotTrimmedAway() {
        // 改动落在词典词内时保留完整词映射，不裁成单字或碎片
        assertEquals(listOf("配制器" to "配置器"),
            Learner.learn("这个配制器很好用", "这个配置器很好用", Tokenizer(setOf("这个", "配制", "配置器", "很好用"))))
    }

    @Test fun realDeviceProperNounEditsLearnWordMappings() {
        // 真机案例（learned.json 曾学成整句字面映射）：两个专有名词修改各自学成词级映射
        val old = " 例如说我们现在需要考虑 AGENT 和拍GENT 以及 嘴巴分刺之类的东西"
        val new = " 例如说我们现在需要考虑 AGENT 和Pi AGENT 以及 jieba之类的东西"
        assertEquals(
            listOf("拍GENT" to "Pi AGENT", "嘴巴分刺" to "jieba"),
            Learner.learn(old, new, tk),
        )
    }
}
