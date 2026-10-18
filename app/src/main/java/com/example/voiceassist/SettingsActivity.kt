package com.example.voiceassist

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.*
import com.example.voiceassist.asr.AsrEngine
import com.example.voiceassist.asr.ModelCatalog
import com.example.voiceassist.asr.ModelDownloadService
import com.example.voiceassist.data.*
import com.example.voiceassist.net.ServerDirectories
import com.example.voiceassist.net.CaptureDelivery
import java.util.concurrent.Executors

class SettingsActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var modelStatus: TextView? = null
    private var modelProgress: ProgressBar? = null
    private var modelAction: Button? = null
    private var modelEntry: TextView? = null
    private var microphoneStatus: TextView? = null
    private val modelPoll = object : Runnable {
        override fun run() { renderModel(); main.postDelayed(this, 500) }
    }
    private val mayChangeConnection get() = intent.getBooleanExtra("mayChangeConnection",true)
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); VocabMigration.run(this); showSettings() }
    private fun body(): LinearLayout {
        modelStatus = null; modelProgress = null; modelAction = null; modelEntry = null; microphoneStatus = null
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
    private fun LinearLayout.section(title: String): LinearLayout {
        label(title)
        return LinearLayout(this@SettingsActivity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(getColor(R.color.surface_floating)); cornerRadius = dp(12).toFloat()
            }
            this@section.addView(this)
        }
    }

    /** A navigation row has a label and current state; buttons are reserved for actions. */
    private fun LinearLayout.settingRow(title: String, detail: String, action: () -> Unit): TextView {
        if (childCount > 0) addView(View(this@SettingsActivity).apply {
            setBackgroundColor(getColor(R.color.surface_app))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
        val row = LinearLayout(this@SettingsActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
            minimumHeight = dp(68); setPadding(dp(16), dp(12), dp(16), dp(12))
            isFocusable = true; setOnClickListener { action() }
            val attrs = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
            foreground = attrs.getDrawable(0); attrs.recycle()
        }
        val texts = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this@SettingsActivity).apply { text = title; textSize = 16f; setTextColor(getColor(R.color.text_primary)) })
        val summary = TextView(this@SettingsActivity).apply {
            text = detail; textSize = 13f; setTextColor(getColor(R.color.text_secondary)); setPadding(0, dp(4), 0, 0)
        }
        texts.addView(summary)
        row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(this@SettingsActivity).apply {
            text = "›"; textSize = 24f; setPadding(dp(12), 0, 0, 0); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        addView(row)
        return summary
    }

    private fun showSettings() {
        val body = body()
        if (intent.getBooleanExtra("modelOnly", false)) {
            body.button("返回") { finish() }
            addModelSettings(body)
            return
        }
        body.button("返回 Pi Web") { finish() }
        val connections = body.section("Pi Web 连接")
        if (!mayChangeConnection) connections.addView(TextView(this).apply {
            text = "网页有未发送内容或请求进行中，请返回处理后再切换或修改当前连接。"
            setPadding(dp(16), dp(12), dp(16), dp(12))
        })
        SettingsStore.profiles(this).forEach { profile ->
            val active = profile.id == SettingsStore.activeId(this)
            connections.settingRow(profile.name, (if (active) "当前使用 · " else "") + profile.url) { edit(profile) }
        }
        connections.settingRow("添加连接", "配置 Pi Web 地址和默认工作目录") { edit(null) }

        val voice = body.section("语音")
        voice.settingRow("文字整理", "配置云端 API，修正断句和语气词") {
            startActivity(Intent(this, RefinementSettingsActivity::class.java))
        }
        modelEntry = voice.settingRow("离线语音模型", "") {
            startActivity(Intent(this, SettingsActivity::class.java).putExtra("modelOnly", true))
        }
        microphoneStatus = voice.settingRow("麦克风权限", "") {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
        voice.settingRow("系统语音入口", "设置默认数字助手或启用语音输入法") {
            AlertDialog.Builder(this).setTitle("系统语音入口").setItems(arrayOf("默认数字助手", "语音输入法")) { _, which ->
                startActivity(Intent(if (which == 0) Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS else Settings.ACTION_INPUT_METHOD_SETTINGS))
            }.show()
        }

        val vocabulary = body.section("词库")
        vocabulary.settingRow("热词", "优先识别姓名、术语等专有名词") { showHotwords() }
        vocabulary.settingRow("纠错映射", "管理手动添加和自动学到的词语替换") { showMappings() }
        renderModel()
    }

    private fun addModelSettings(body: LinearLayout) {
        body.label("语音模型")
        body.addView(TextView(this).apply {
            text = "Qwen3-ASR · 约 ${ModelCatalog.totalBytes / 1_000_000} MB\n建议连接 Wi-Fi。下载后可离线识别，应用升级保留模型，卸载后需重新下载。\n可在后台下载；下载失败后重新下载。"
        })
        modelStatus = TextView(this).apply { setPadding(0, dp(12), 0, dp(4)); body.addView(this) }
        modelProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; body.addView(this)
        }
        modelAction = Button(this).apply {
            minHeight = dp(48)
            setOnClickListener {
                if (ModelDownloadService.status.active) {
                    ModelDownloadService.cancel(this@SettingsActivity)
                } else {
                    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
                    }
                    runCatching { ModelDownloadService.start(this@SettingsActivity) }
                        .onFailure { Toast.makeText(this@SettingsActivity, "无法开始下载：${it.message}", Toast.LENGTH_LONG).show() }
                }
                isEnabled = false // Service publishes its state on the next main-loop iteration.
            }
            body.addView(this)
        }
        renderModel()
    }

    private fun renderModel() {
        microphoneStatus?.text = if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) "已授权" else "未授权 · 录音前需要开启"
        if (modelStatus == null && modelEntry == null) return
        val ready = ModelDownloadService.store(this).isReady()
        val state = ModelDownloadService.status
        val amount = "${state.bytes / 1_000_000} / ${ModelCatalog.totalBytes / 1_000_000} MB"
        modelEntry?.text = when {
            ready -> "已就绪 · 可离线识别"
            state.active -> "${state.message} · $amount"
            else -> "未下载 · 语音功能需要先下载模型"
        }
        modelStatus?.text = when {
            ready -> "已下载 · 可离线识别"
            state.active -> "${state.message} · $amount"
            state.message.isNotEmpty() -> state.message
            else -> "尚未下载，语音功能暂不可用"
        }
        modelProgress?.apply {
            visibility = if (state.active && !ready) View.VISIBLE else View.GONE
            isIndeterminate = state.message.contains("校验") || state.bytes == 0L
            progress = (state.bytes * 1000 / ModelCatalog.totalBytes).toInt()
        }
        modelAction?.apply {
            isEnabled = !ready && !state.stopping
            text = when {
                ready -> "模型已就绪"
                state.stopping -> "正在取消…"
                state.active -> "取消下载"
                state.message.isNotEmpty() -> "重新下载"
                else -> "下载模型（约 ${ModelCatalog.totalBytes / 1_000_000} MB）"
            }
        }
    }

    override fun onStart() { super.onStart(); main.post(modelPoll) }
    override fun onStop() { main.removeCallbacks(modelPoll); super.onStop() }

    /** 热词列表：点按编辑（可删除、可添加），与映射一致的交互。 */
    private fun showHotwords() {
        val words = HotwordStore.load(this)
        AlertDialog.Builder(this).setTitle("热词（点按编辑；识别时偏向这些词，同音错写自动纠正）")
            .setItems(words.toTypedArray()) { _, which -> editHotwordDialog(words[which]) }
            .setNeutralButton("添加热词") { _,_ -> editHotwordDialog("") }
            .setNegativeButton("关闭", null).show()
    }

    private fun editHotwordDialog(original: String) {
        val input = EditText(this).apply { setText(original); hint = "热词（如：jieba 分词）" }
        val isNew = original.isEmpty()
        AlertDialog.Builder(this).setTitle(if (isNew) "添加热词" else "编辑热词").setView(input)
            .setNegativeButton("取消", null)
            .setNeutralButton("删除") { _,_ ->
                if (!isNew) {
                    HotwordStore.remove(this, original)
                    AsrEngine.get(this).refreshHotwords()
                }
                showHotwords()
            }
            .setPositiveButton("保存") { _,_ ->
                val word = input.text.toString().trim()
                if (word.isEmpty()) return@setPositiveButton
                val current = HotwordStore.load(this).toMutableList()
                val idx = current.indexOf(original)
                if (!isNew && idx >= 0) current[idx] = word
                else if (word !in current) current.add(word)
                HotwordStore.save(this, current)
                AsrEngine.get(this).refreshHotwords()
                showHotwords()
            }.show()
    }

    /** 映射列表：手动与自动学习统一展示为“误写 → 正确的词”，点按即可编辑或删除。 */
    private fun showMappings() {
        val rows = MappingStore.all(this).sortedByDescending { it.count }
        AlertDialog.Builder(this).setTitle("映射（点按编辑；命中即替换，词条同时并入热词偏置）")
            .setItems(rows.map { "${it.wrong} → ${it.right}" }.toTypedArray()) { _, which ->
                editMappingDialog(rows[which].wrong, rows[which].right)
            }
            .setNeutralButton("添加映射") { _,_ -> editMappingDialog("", "") }
            .setNegativeButton("关闭", null).show()
    }

    private fun editMappingDialog(wrongOriginal: String, rightOriginal: String) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), 0)
        }
        box.addView(EditText(this).apply { setText(wrongOriginal); hint = "识别成的错写（如：嘴巴分刺）" })
        box.addView(EditText(this).apply { setText(rightOriginal); hint = "正确的词（如：jieba）" })
        val isNew = wrongOriginal.isEmpty() && rightOriginal.isEmpty()
        AlertDialog.Builder(this).setTitle(if (isNew) "添加映射" else "编辑映射").setView(box)
            .setNegativeButton("取消", null)
            .setNeutralButton("删除") { _,_ ->
                if (!isNew) {
                    MappingStore.remove(this, wrongOriginal, rightOriginal)
                    AsrEngine.get(this).refreshHotwords()
                }
                showMappings()
            }
            .setPositiveButton("保存") { _,_ ->
                val w = (box.getChildAt(0) as EditText).text.toString().trim()
                val r = (box.getChildAt(1) as EditText).text.toString().trim()
                if (w.isEmpty() || r.isEmpty()) return@setPositiveButton
                if (!isNew) MappingStore.remove(this, wrongOriginal, rightOriginal)
                MappingStore.put(this, w, r)
                AsrEngine.get(this).refreshHotwords()
                showMappings()
            }.show()
    }
    private fun edit(existing: ServerProfile?) {
        val body=body(); val id=existing?.id ?: SettingsStore.newId()
        body.label(if(existing == null) "添加连接" else "编辑连接")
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
        body.label("HTTP 仅用于可信局域网。目录列表只读，不创建目录。修改地址或密码会清空默认目录与记忆目标，请重新选择。")
        fun save(activate: Boolean) {
            runCatching {
                // 空名 Profile 在列表里是无字可点的空白按钮，保存前拦截
                val newName=name.text.toString().trim()
                require(newName.isNotEmpty()) { "请填写连接名称" }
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
                text = "删除连接"
                setTextColor(getColor(R.color.recording_red))
                minHeight = dp(48)
                setOnClickListener {
                    if(existing.id == SettingsStore.activeId(this@SettingsActivity) && !mayChangeConnection) { this@SettingsActivity.toast("请先返回网页处理未发送内容，再删除当前连接"); return@setOnClickListener }
                    val inFlight = if (CaptureDelivery.shared.isSending(existing.id)) " 此连接有请求正在提交，删除不会撤销服务器请求。" else ""
                    AlertDialog.Builder(this@SettingsActivity).setTitle("删除 ${existing.name}？").setMessage("删除此连接和默认目录；不删除服务器上的会话。当前连接删除后会切换到剩余的第一个。" + inFlight)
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
