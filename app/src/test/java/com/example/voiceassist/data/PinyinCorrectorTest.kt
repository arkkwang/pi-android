package com.example.voiceassist.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinyinCorrectorTest {

    @Test fun explicitMappingReplacesLiterally() {
        val r = PinyinCorrector.correct("用热磁写个东西", mappings = listOf("热磁" to "热词"))
        assertEquals("用热词写个东西", r.text)
        assertTrue(r.appliedWords.any { it.contains("热磁→热词") })
    }

    @Test fun exactHomophoneTwoCharWordReplaced() {
        val r = PinyinCorrector.correct("热磁的用法", hotwords = listOf("热词"))
        assertEquals("热词的用法", r.text)
    }

    @Test fun fuzzyInitialZhZ() {
        val r = PinyinCorrector.correct("祖机重启了", hotwords = listOf("主机"))
        assertEquals("主机重启了", r.text)
    }

    @Test fun fuzzyFinalInIng() {
        val r = PinyinCorrector.correct("这个人名不错", hotwords = listOf("人民"))
        assertEquals("这个人民不错", r.text)
    }

    @Test fun fuzzyInitialFN() {
        val r = PinyinCorrector.correct("户费已结", hotwords = listOf("付费"))
        assertEquals("付费已结", r.text)
    }

    @Test fun twoCharWordRejectsTwoFuzzySyllables() {
        // 支持 zhichi vs 字词 zici：两个音节都模糊 → 不替换
        val r = PinyinCorrector.correct("这个字词用错了", hotwords = listOf("支持"))
        assertEquals("这个字词用错了", r.text)
    }

    @Test fun mappingsJoinLongerWrongFirst() {
        val r = PinyinCorrector.correct(
            "改特哈勃上搜的",
            hotwords = emptyList(),
            mappings = listOf("改特哈勃" to "GitHub"),
        )
        assertEquals("GitHub上搜的", r.text)
    }

    @Test fun exactMatchesSkipWithoutFalseNegative() {
        val r = PinyinCorrector.correct("热词是真的", hotwords = listOf("热词"))
        assertEquals("热词是真的", r.text)
    }

    @Test fun latinCaseNormalized() {
        val r = PinyinCorrector.correct("把github配上", hotwords = listOf("GitHub"))
        assertEquals("把GitHub配上", r.text)
    }

    @Test fun longerLearnedContextWinsOverContainedWordRegardlessOfOrder() {
        val mappings = listOf("功嫩" to "功能", "功嫩三神好用" to "功能session好用")
        assertEquals("功能session好用", PinyinCorrector.correct("功嫩三神好用", emptyList(), mappings).text)
    }

    @Test fun learnedReplacementsDoNotCascadeWithinOnePass() {
        val mappings = listOf("原文" to "修改", "修改" to "其他")
        assertEquals("修改 其他", PinyinCorrector.correct("原文 修改", emptyList(), mappings).text)
    }

    @Test fun longerMappingWinsAtSamePosition() {
        // 统一映射后不再区分手动/自动来源：更长的误写（更具体）优先命中
        assertEquals("自动好用", PinyinCorrector.correct("原文好用",
            hotwords = emptyList(),
            mappings = listOf("原文" to "手动", "原文好用" to "自动好用")).text)
    }
}
