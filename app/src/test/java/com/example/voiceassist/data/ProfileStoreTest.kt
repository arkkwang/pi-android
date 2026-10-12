package com.example.voiceassist.data

import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

class ProfileStoreTest {
    private fun context(): Context {
        val stores=mutableMapOf<String,SharedPreferences>()
        return mock(Context::class.java).also { context ->
            `when`(context.getSharedPreferences(anyString(),anyInt())).thenAnswer { args -> stores.getOrPut(args.getArgument(0)) { MemoryPreferences() } }
        }
    }
    @Test fun legacySingleConnectionIsNotLoadedOrMigrated() {
        val c=context()
        c.getSharedPreferences("voice_assist_settings",0).edit().putString("piweb_url","http://old:30141").commit()
        assertNull(SettingsStore.active(c)); assertTrue(SettingsStore.profiles(c).isEmpty())
    }
    private fun profile(id: String) = ServerProfile(id,id,"http://localhost:30141","secret","/$id")
    @Test fun identicalServerProfilesKeepDefaultsTargetsAndDraftsSeparate() {
        val c=context(); val a=SettingsStore.save(c,profile("a")); val b=SettingsStore.save(c,profile("b"))
        assertEquals(a,SettingsStore.active(c))
        SettingsStore.rememberTarget(c,"/a/current")
        val draft=Draft.capture("private a","/a/current",null,"replace")
        DraftStore.save(c,draft)
        SettingsStore.activate(c,b.id)
        assertEquals("/b",SettingsStore.cwd(c)); assertEquals("/b",SettingsStore.targetCwd(c,b)); assertNull(DraftStore.load(c))
        SettingsStore.rememberTarget(c,"/b/current")
        DraftStore.clear(c,draft.id) // B's ACK cannot clear A.
        SettingsStore.activate(c,a.id)
        assertEquals("/a",SettingsStore.cwd(c)); assertEquals("/a/current",SettingsStore.targetCwd(c,a)); assertEquals(draft,DraftStore.load(c))
    }
    @Test fun connectionEditsRotateScopeButNameAndDefaultEditsDoNot() {
        val c=context(); val a=SettingsStore.save(c,profile("a"))
        SettingsStore.rememberTarget(c,"/old-target")
        val renamed=SettingsStore.save(c,a.copy(name="renamed",cwd="/new-default"))
        assertEquals(a.id,renamed.id)
        val updated=SettingsStore.save(c,renamed.copy(password="different"))
        assertNotEquals(a.id,updated.id); assertEquals(updated,SettingsStore.active(c))
        assertEquals("/new-default",SettingsStore.targetCwd(c,updated)); assertNull(DraftStore.load(c))
        assertFalse(SettingsStore.profiles(c).any { it.id==a.id })
    }
    @Test fun pendingDraftBlocksChangingItsConnection() {
        val c=context(); val a=SettingsStore.save(c,profile("a"))
        DraftStore.save(c,Draft.capture("pending","/a",null,"replace"))
        assertTrue(runCatching { SettingsStore.save(c,a.copy(url="http://other:30141")) }.isFailure)
        assertEquals(a,SettingsStore.active(c)); assertEquals("pending",DraftStore.load(c)?.text)
    }
    @Test fun lateCaptureStaysWithOriginalProfileAndDeleteCleansOnlyThatProfile() {
        val c=context(); val a=SettingsStore.save(c,profile("a")); val b=SettingsStore.save(c,profile("b"))
        SettingsStore.activate(c,b.id)
        DraftStore.completeCapture(c,"late a","/a",null,a.id)
        assertNull(DraftStore.load(c)); assertEquals("late a",DraftStore.load(c,a.id)?.text)
        DraftStore.save(c,Draft.capture("keep b","/b",null,"replace"))
        SettingsStore.delete(c,a.id)
        assertEquals(b,SettingsStore.active(c)); assertNull(DraftStore.load(c,a.id)); assertEquals("keep b",DraftStore.load(c)?.text)
        SettingsStore.delete(c,b.id)
        assertNull(SettingsStore.active(c)); assertNull(DraftStore.load(c)); assertTrue(SettingsStore.profiles(c).isEmpty())
    }
    @Test fun deletingActiveSelectsRemainingProfileAndUnknownActivationFails() {
        val c=context(); SettingsStore.save(c,profile("a")); val b=SettingsStore.save(c,profile("b"))
        SettingsStore.delete(c,"a"); assertEquals(b,SettingsStore.active(c))
        assertTrue(runCatching { SettingsStore.activate(c,"missing") }.isFailure); assertEquals(b,SettingsStore.active(c))
    }
    private class MemoryPreferences : SharedPreferences {
        private val values=mutableMapOf<String,Any?>()
        override fun getAll(): MutableMap<String, *> = values.toMutableMap()
        override fun getString(key: String?, defValue: String?) = values[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?) = defValues
        override fun getInt(key: String?, defValue: Int) = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long) = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float) = values[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean) = values[key] as? Boolean ?: defValue
        override fun contains(key: String?) = values.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val changes=mutableMapOf<String,Any?>(); private var clear=false
            override fun putString(key: String?, value: String?) = apply { changes[key!!]=value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { changes[key!!]=values }
            override fun putInt(key: String?, value: Int) = apply { changes[key!!]=value }
            override fun putLong(key: String?, value: Long) = apply { changes[key!!]=value }
            override fun putFloat(key: String?, value: Float) = apply { changes[key!!]=value }
            override fun putBoolean(key: String?, value: Boolean) = apply { changes[key!!]=value }
            override fun remove(key: String?) = apply { changes[key!!]=null }
            override fun clear() = apply { clear=true }
            override fun commit(): Boolean { if(clear) values.clear(); changes.forEach { (key,value)-> if(value==null) values.remove(key) else values[key]=value }; return true }
            override fun apply() { commit() }
        }
    }
}
