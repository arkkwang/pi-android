package com.example.voiceassist.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** 映射来源（手动/自动）的 upsert 规则。 */
class MappingStoreLogicTest {
    private val auto = MappingStore.SOURCE_AUTO
    private val manual = MappingStore.SOURCE_MANUAL

    @Test fun autoNewEntryThenDuplicateBumpsCount() {
        val l = mutableListOf<MappingStore.Mapping>()
        MappingStore.upsertMapping(l, "拍 AGENT", "PI AGENT", auto, bumpCount = true)
        MappingStore.upsertMapping(l, "拍 AGENT", "PI AGENT", auto, bumpCount = true)
        assertEquals(1, l.size)
        assertEquals(2, l[0].count)
        assertEquals(auto, l[0].source)
    }

    @Test fun manualUpsertOverridesAutoEntry() {
        val l = mutableListOf<MappingStore.Mapping>()
        MappingStore.upsertMapping(l, "拍 AGENT", "PI AGENT", auto, bumpCount = true)
        MappingStore.upsertMapping(l, "拍 AGENT", "Pi Agent", manual, bumpCount = false)
        assertEquals(1, l.size)
        assertEquals("Pi Agent", l[0].right)
        assertEquals(manual, l[0].source)
    }

    @Test fun autoDoesNotOverwriteManualEntry() {
        val l = mutableListOf<MappingStore.Mapping>()
        MappingStore.upsertMapping(l, "拍 AGENT", "Pi Agent", manual, bumpCount = false)
        MappingStore.upsertMapping(l, "拍 AGENT", "PI AGENT", auto, bumpCount = true)
        assertEquals(1, l.size)
        assertEquals("Pi Agent", l[0].right)
        assertEquals(manual, l[0].source)
    }

    @Test fun blankOrIdenticalIgnored() {
        val l = mutableListOf<MappingStore.Mapping>()
        MappingStore.upsertMapping(l, "", "x", auto, bumpCount = true)
        MappingStore.upsertMapping(l, "x", "", auto, bumpCount = true)
        MappingStore.upsertMapping(l, "x", "X", auto, bumpCount = true)
        assertEquals(0, l.size)
    }
}
