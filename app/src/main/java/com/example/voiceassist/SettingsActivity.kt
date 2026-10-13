package com.example.voiceassist

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.*
import com.example.voiceassist.data.*
import com.example.voiceassist.net.ServerDirectories
import com.example.voiceassist.net.CaptureDelivery
import java.util.concurrent.Executors

class SettingsActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private val mayChangeConnection get() = intent.getBooleanExtra("mayChangeConnection",true)
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); showSettings() }
    private fun body(): LinearLayout {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20),dp(20),dp(20),dp(32))
        }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(content) })
        return content
    }
    private fun LinearLayout.label(value: String) { addView(TextView(this@SettingsActivity).apply { text=value; textSize=18f; setPadding(0,dp(16),0,dp(4)) }) }
    private fun LinearLayout.button(value: String, action: () -> Unit) { addView(Button(this@SettingsActivity).apply { text=value; minHeight=dp(48); setOnClickListener { action() } }) }
    private fun LinearLayout.input(title: String,value: String,type: Int = InputType.TYPE_CLASS_TEXT): EditText {
        label(title)
        return EditText(this@SettingsActivity).apply { setText(value); inputType=type; minHeight=dp(48); importantForAutofill=android.view.View.IMPORTANT_FOR_AUTOFILL_NO }.also { addView(it) }
    }
    private fun showSettings() {
        val body=body()
        body.label("Pi Web · Profiles")
        body.button("返回 Pi Web") { finish() }
        if (!mayChangeConnection) body.label("网页有未发送内容或请求进行中。可查看设置；请返回处理后再切换或修改当前连接。")
        SettingsStore.profiles(this).forEach { profile ->
            body.button((if (profile.id == SettingsStore.activeId(this)) "✓ " else "") + profile.name) { edit(profile) }
        }
        body.button("新增 Profile") { edit(null) }
        body.button("权限与输入方式") {
            AlertDialog.Builder(this).setTitle("权限与输入方式").setItems(arrayOf("授权麦克风","默认数字助手","语音输入法")) { _, which ->
                when(which) { 0 -> requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),1)
                    1 -> startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                    2 -> startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
            }.show()
        }
        body.button("个人词库") {
            val words=EditText(this).apply { setText(VocabStore.load(this@SettingsActivity).joinToString("\n")); minLines=4 }
            AlertDialog.Builder(this).setTitle("个人词库（每行一词；误写=词条 为强制映射）").setView(words).setNegativeButton("取消",null)
                .setPositiveButton("保存") { _,_ -> VocabStore.save(this,words.text.lines()); toast("词库已保存") }.show()
        }
        body.button("自动学习（映射）") { showLearned() }
    }

    /** 自动学习映射：点按删除该条；清空后重新从零积累。 */
    private fun showLearned() {
        val maps=LearnedStore.mappings(this).sortedByDescending { it.count }
        if (maps.isEmpty()) { toast("暂无自动学习映射，手改过的同音错词会出现在这里"); return }
        val items=maps.map { "${it.wrong} → ${it.right} ×${it.count}" }
        AlertDialog.Builder(this).setTitle("自动学习映射（点按删除该条）")
            .setItems(items.toTypedArray()) { _, which ->
                val m=maps[which]; LearnedStore.removeMapping(this,m.wrong,m.right); toast("已删除映射")
                showLearned()
            }
            .setPositiveButton("清空学习内容") { _,_ -> LearnedStore.clear(this); toast("已清空") }
            .setNegativeButton("关闭",null).show()
    }
    private fun edit(existing: ServerProfile?) {
        val body=body(); val id=existing?.id ?: SettingsStore.newId()
        body.label(if(existing == null) "新增 Profile" else "编辑 Profile")
        val name=body.input("名称",existing?.name.orEmpty())
        val url=body.input("Pi Web 地址",existing?.url.orEmpty(),InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val password=body.input("密码（无密码可留空）",existing?.password.orEmpty(),InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        body.label("默认工作目录（可选）")
        val cwd=TextView(this).apply { text=existing?.cwd.orEmpty(); hint="未设置"; textSize=16f; setPadding(0,dp(8),0,dp(8)) }.also { body.addView(it) }
        body.button("手动粘贴 / 编辑路径") {
            val field=EditText(this).apply { setText(cwd.text) }
            AlertDialog.Builder(this).setTitle("服务器上的绝对路径").setView(field).setNegativeButton("取消",null)
                .setPositiveButton("使用") { _,_ -> cwd.text=field.text.toString().trim() }.show()
        }
        val resetDirectory=object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { cwd.text="" }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        }
        url.addTextChangedListener(resetDirectory); password.addTextChangedListener(resetDirectory)
        body.button("从服务器选择目录") {
            runCatching { VoicePolicy.origin(url.text.toString()) }.onSuccess {
                val capturedUrl=url.text.toString(); val capturedPassword=password.text.toString()
                chooseDirectory(ServerDirectories(capturedUrl,capturedPassword)) { path ->
                    if(url.text.toString() == capturedUrl && password.text.toString() == capturedPassword) cwd.setText(path)
                    else toast("连接已改变，请重新选择目录")
                }
            }.onFailure { toast("请先填写有效地址和密码") }
        }
        body.button("不设置默认目录") { cwd.setText("") }
        body.label("HTTP 仅用于可信局域网。目录列表只读，不创建目录。修改地址或密码会清空默认目录与记忆目标，请重新选择；有录音草稿时不能修改连接。")
        fun save(activate: Boolean) {
            runCatching {
                // 空名 Profile 在列表里是无字可点的空白按钮，保存前拦截
                val newName=name.text.toString().trim()
                require(newName.isNotEmpty()) { "请填写 Profile 名称" }
                val profile=ServerProfile(id,newName,url.text.toString().trim(),password.text.toString(),cwd.text.toString().trim())
                val active=SettingsStore.active(this)
                require(mayChangeConnection || (active != null && (!activate || active.id == id) && (active.id != id || active.connection() == profile.connection()))) { "请先返回网页处理未发送内容或等待请求完成，再修改当前连接或切换" }
                val saved=SettingsStore.save(this,profile)
                if(activate) SettingsStore.activate(this,saved.id)
            }.onSuccess { if(activate) finish() else { toast("已保存"); showSettings() } }.onFailure { toast(it.message ?: "保存失败") }
        }
        // 保存/放弃是一组常规动作，相邻可就近选择；删除恢复代价高，后置并拉开距离、红字警示
        body.button("保存") { save(false) }
        body.button("保存并使用") { save(true) }
        body.button("取消") { showSettings() }
        if(existing != null) {
            body.addView(View(this).apply { minimumHeight = dp(32) })
            body.addView(Button(this).apply {
                text = "删除 Profile"
                setTextColor(getColor(R.color.recording_red))
                minHeight = dp(48)
                setOnClickListener {
                    if(existing.id == SettingsStore.activeId(this@SettingsActivity) && !mayChangeConnection) { this@SettingsActivity.toast("请先返回网页处理未发送内容，再删除当前 Profile"); return@setOnClickListener }
                    val inFlight = if (CaptureDelivery.shared.isSending(existing.id)) " 此连接有请求正在提交，删除不会撤销服务器请求。" else ""
                    AlertDialog.Builder(this@SettingsActivity).setTitle("删除 ${existing.name}？").setMessage("删除此连接、默认目录和本地录音草稿；不删除服务器上的会话。当前 Profile 删除后会切换到剩余的第一个。" + inFlight)
                        .setNegativeButton("取消",null).setPositiveButton("删除") { _,_ ->
                            runCatching { SettingsStore.delete(this@SettingsActivity,existing.id) }.onSuccess { showSettings() }.onFailure { this@SettingsActivity.toast("删除失败") }
                        }.show()
                }
            })
        }
    }
    private fun chooseDirectory(client: ServerDirectories, selected: (String) -> Unit) {
        val content=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(16),0,dp(16),0) }
        val status=TextView(this); content.addView(status)
        val list=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        content.addView(ScrollView(this).apply { addView(list) },LinearLayout.LayoutParams(-1,dp(320)))
        val dialog=AlertDialog.Builder(this).setTitle("服务器目录").setView(content).setNegativeButton("取消",null).create()
        var generation=0
        fun load(path: String?, recent: Boolean = false) {
            val stamp=++generation; status.text="读取中…"; list.removeAllViews()
            io.execute {
                val result=runCatching { if(recent) Pair(null,client.recent()) else Pair(client.browse(path),emptyList()) }
                runOnUiThread {
                    if(isDestroyed || !dialog.isShowing || generation != stamp) return@runOnUiThread
                    result.onSuccess { (page,paths) ->
                        status.text=page?.path?.ifEmpty { "选择磁盘" } ?: "最近项目（来自会话）"
                        if(page != null) {
                            if(page.path.isNotBlank()) list.button("使用此目录") { selected(page.path); dialog.dismiss() }
                            if(page.parent != null) list.button("上一级") { load(page.parent) }
                            else if(page.path.isNotBlank()) list.button("磁盘 / 起始目录") { load(null) }
                            page.entries.forEach { item -> list.button(item.name) { load(item.path) } }
                            if(page.entries.isEmpty()) list.label("没有子目录")
                        } else {
                            if(paths.isEmpty()) list.label("暂无最近项目，请浏览目录或手动粘贴")
                            paths.forEach { value -> list.button(value.trimEnd('/','\\').substringAfterLast('/').substringAfterLast('\\') + "\n" + value) { selected(value); dialog.dismiss() } }
                        }
                    }.onFailure { error ->
                        val safe=error.message?.takeIf { it.startsWith("PiWeb 登录失败") || it.startsWith("目录读取失败") }?.take(160) ?: "网络不可用或服务器响应格式不支持"
                        status.text="$safe。可重试或取消后手动粘贴路径"; list.button("重试") { load(path,recent) }
                    }
                }
            }
        }
        content.button("最近项目") { load(null,true) }
        content.button("浏览服务器目录") { load(null) }
        dialog.show(); load(null,true)
    }
    override fun onDestroy() { io.shutdownNow(); super.onDestroy() }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun toast(text: String) { Toast.makeText(this,text,Toast.LENGTH_LONG).show() }
}
