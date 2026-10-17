package com.example.voiceassist

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.*
import android.widget.*
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.voiceassist.data.*
import com.example.voiceassist.net.WebAuthentication
import com.example.voiceassist.net.CaptureDelivery
import org.json.JSONObject
import java.util.concurrent.Executors

/** Original Pi Web, unchanged. The APK injects an independent gesture/voice adapter. */
class MainActivity : Activity() {
    private var web: WebView? = null
    private val fileChooser by lazy { WebFileChooser(this,73) }
    private var trustedOrigin = ""
    private var reply: JavaScriptReplyProxy? = null
    private var pageGeneration = 0
    private var recording = false
    private var recordingConnection: ConnectionConfig? = null
    private var resumed = false
    private var connection: ConnectionConfig? = null
    private val sessionNavigation = SessionNavigation()
    private val handoff = DraftHandoff()
    private val profileFallback = ProfileFallback()
    private var loadStarted = 0L
    private fun configuredConnection() = SettingsStore.active(this)?.connection() ?: ConnectionConfig("","pi","")
    private val io = Executors.newSingleThreadExecutor()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VoiceTiming.configure(this); VoiceTiming.mark("main.create")
        WebView.setWebContentsDebuggingEnabled(applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
        acceptNavigationIntent(intent)
        VoiceTiming.mark("main.create pending=" + sessionNavigation.pendingSession?.take(8))
        openFrontend()
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent)
        VoiceTiming.mark("main.intent.reuse")
        acceptNavigationIntent(intent)
        VoiceTiming.mark("main.intent.reuse pending=" + sessionNavigation.pendingSession?.take(8))
        // onResume validates the current connection before notifying the retained trusted page.
    }
    override fun onResume() {
        super.onResume(); resumed = true
        VoiceTiming.mark("main.resume")
        if (connection != configuredConnection()) {
            profileFallback.reset() // 连接已被外部改变，回退轮次重新计
            openFrontend()
        }
        else {
            // WebView 已创建不代表登录完成；Cookie 就绪前不能导航或消费目标。
            web?.let { view -> sessionNavigation.takeReadySession(SettingsStore.activeId(this))?.let { id ->
                VoiceTiming.mark("main.resume.navigate " + id.take(8))
                reply = null // Do not hand a draft to the previous page before onPageStarted arrives.
                view.loadUrl(sessionUrl(id))
                intent.removeExtra(EXTRA_TARGET_SESSION)
                intent.removeExtra(EXTRA_TARGET_PROFILE)
            } }
            reply?.let { send(it,state()) }; deliverHandoff()
        }
    }
    private fun acceptNavigationIntent(intent: Intent) {
        if (!intent.hasExtra(EXTRA_TARGET_SESSION) && !intent.getBooleanExtra(EXTRA_DRAFT_HANDOFF, false)) return
        val profile = intent.getStringExtra(EXTRA_TARGET_PROFILE) ?: SettingsStore.activeId(this)
        if (profile != SettingsStore.activeId(this)) {
            Toast.makeText(this, "录音属于其他 Profile，请切回原 Profile 查看", Toast.LENGTH_LONG).show()
            intent.removeExtra(EXTRA_TARGET_SESSION)
            intent.removeExtra(EXTRA_DRAFT_HANDOFF)
            intent.removeExtra(EXTRA_TARGET_PROFILE)
            return
        }
        if (intent.getBooleanExtra(EXTRA_DRAFT_HANDOFF,false)) handoff.request(profile)
        sessionNavigation.request(intent.getStringExtra(EXTRA_TARGET_SESSION), profile)
    }
    private fun deliverHandoff() {
        if (!handoff.shouldDeliver(resumed,reply != null,SettingsStore.activeId(this))) return
        val draft = DraftStore.load(this)
        val needsReview = draft?.delivery == DraftDelivery.UNCONFIRMED || CaptureDelivery.shared.isSending(SettingsStore.activeId(this))
        val message = if (draft == null || needsReview) state() else JSONObject().put("type","draft").put("draft",draft.json())
        if (send(reply!!,message)) {
            handoff.delivered(); intent.removeExtra(EXTRA_DRAFT_HANDOFF); intent.removeExtra(EXTRA_TARGET_PROFILE); VoiceTiming.mark("draft.handoff.delivered")
        }
    }
    override fun onPause() { resumed = false; super.onPause() }
    private fun fail(message: String, retryable: Boolean = true) {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24,48,24,24) }
        layout.addView(TextView(this).apply { text = message; textSize = 18f })
        layout.addView(Button(this).apply { text = "连接与权限设置"; minHeight = 48; setOnClickListener { startActivityForResult(Intent(this@MainActivity, SettingsActivity::class.java),72) } })
        // 地址未配置或无效时重试必然同样失败，只给设置入口；重试留给网络类瞬时失败
        if (retryable) layout.addView(Button(this).apply { text = "重试"; minHeight = 48; setOnClickListener { profileFallback.reset(); openFrontend() } })
        setContentView(layout)
    }
    private fun openFrontend() {
        pageGeneration++; val generation = pageGeneration; reply = null
        sessionNavigation.beginAuthentication()
        fileChooser.cancel()
        web?.destroy(); web = null
        val config = configuredConnection(); connection = config
        loadStarted = VoiceTiming.now(); VoiceTiming.mark("frontend.create generation=$generation")
        // 地址无效/未配置是“当前 Profile 不可用”，自动试下一个；WebView 能力不足是设备问题，只给提示。
        val origin = runCatching { VoicePolicy.origin(config.url) }.getOrElse { fallbackOrFail(it); return }
        runCatching {
            require(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) { "系统 WebView 不支持安全 Profile 隔离，请更新 Android System WebView" }
        }.onFailure { fail(it.message ?: "请先设置连接地址", retryable = false); return }
        trustedOrigin = origin
        val overlay = "window.__voiceProfileId=" + JSONObject.quote(config.profileId) + ";" + assets.open("pi-web-overlay.js").bufferedReader().use { it.readText() }
        val view = WebView(this); web = view
        view.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; allowFileAccess = false; allowContentAccess = true; mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW }
        view.webChromeClient = fileChooser
        CookieManager.getInstance().setAcceptThirdPartyCookies(view,false)
        view.webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView?, url: String?, icon: android.graphics.Bitmap?) { if (generation == pageGeneration) { reply = null; VoiceTiming.mark("page.started",loadStarted) } }
            override fun onPageFinished(v: WebView?, url: String?) {
                VoiceTiming.mark("page.finished",loadStarted)
                if (generation == pageGeneration && url != null && runCatching { VoicePolicy.origin(url) }.getOrNull() == trustedOrigin) v?.evaluateJavascript(overlay,null)
            }
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val url = request.url.toString()
                val origin = runCatching { VoicePolicy.origin(url) }.getOrNull()
                if (origin == trustedOrigin) return false
                if (request.url.scheme == "https") runCatching { startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                return true
            }
            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (generation == pageGeneration && request?.isForMainFrame == true) fail("页面连接失败，请检查网络后重试。草稿和登录状态已保留。")
            }
            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: android.net.http.SslError?) { handler?.cancel() }
        }
        WebViewCompat.addWebMessageListener(view, "VoiceNative", setOf(trustedOrigin)) { _, message, origin, mainFrame, proxy ->
            if (connection != configuredConnection() || generation != pageGeneration || !mainFrame || runCatching { VoicePolicy.origin(origin.toString()) }.getOrNull() != trustedOrigin || isFinishing || isDestroyed) return@addWebMessageListener
            if (reply == null) VoiceTiming.mark("bridge.ready",loadStarted)
            reply = proxy
            runCatching {
                require(message.data != null && message.data!!.length <= 150000) { "请求过大" }
                handle(JSONObject(message.data!!), proxy)
            }.onFailure { send(proxy, JSONObject().put("type","error").put("message", it.message ?: "请求失败")) }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(view,overlay,setOf(trustedOrigin))
        }
        setContentView(TextView(this).apply { text = "正在连接 PiWeb…"; setPadding(24,48,24,24) })
        val password = config.password
        val target = config.url
        io.execute {
            val authStarted = VoiceTiming.now(); VoiceTiming.mark("auth.started")
            val result = runCatching { WebAuthentication.cookies(target,password) }
            VoiceTiming.mark(if (result.isSuccess) "auth.finished" else "auth.failed",authStarted)
            runOnUiThread {
                if (isDestroyed || generation != pageGeneration) return@runOnUiThread
                result.onSuccess { cookies ->
                    val manager = CookieManager.getInstance() // auth 成功：当前 Profile 可用，回退轮次结束
                    profileFallback.reset()
                    fun showAuthenticatedPage() {
                        if (isDestroyed || generation != pageGeneration) return
                        VoiceTiming.mark("cookies.ready",loadStarted)
                        // Cookie persistence can touch disk; the cookies are already installed before loadUrl.
                        io.execute { manager.flush() }
                        setContentView(FrameLayout(this).apply { fitsSystemWindows = true; addView(view, FrameLayout.LayoutParams(-1,-1)) })
                        sessionNavigation.authenticationSucceeded()
                        val session = sessionNavigation.takeReadySession(config.profileId)
                        VoiceTiming.mark("main.initialLoad " + (session?.take(8) ?: "default"))
                        view.loadUrl(session?.let { VoicePolicy.sessionUrl(target, it) } ?: target)
                        if (session != null) {
                            intent.removeExtra(EXTRA_TARGET_SESSION)
                            intent.removeExtra(EXTRA_TARGET_PROFILE)
                        }
                    }
                    // CookieManager is shared across origins/ports. Remove old credentials before installing this profile.
                    manager.removeAllCookies {
                    if (isDestroyed || generation != pageGeneration) return@removeAllCookies
                    if (cookies.isEmpty()) showAuthenticatedPage()
                    else {
                        var pending = cookies.size
                        var failed = false
                        cookies.forEach { cookie -> manager.setCookie(target,cookie) { accepted ->
                            if (!accepted) failed = true
                            pending--
                            if (pending == 0 && !isDestroyed && generation == pageGeneration) {
                                if (failed) fail("无法保存登录状态，请重试") else showAuthenticatedPage()
                            }
                        } }
                    }
                    }
                }.onFailure { fallbackOrFail(it) }
            }
        }
    }
    private fun sessionUrl(sessionId: String) = VoicePolicy.sessionUrl(configuredConnection().url, sessionId)

    /** 当前 Profile 不可用（地址无效/连不上/登录失败）：按保存顺序自动试下一个，选中即成为 active。 */
    private fun fallbackOrFail(error: Throwable) {
        val active = SettingsStore.active(this)
        val next = profileFallback.next(SettingsStore.profiles(this), active?.id.orEmpty())
        if (next == null) {
            val total = SettingsStore.profiles(this).size
            fail((error.message ?: "连接失败") + if (total > 1) "。已依次尝试全部 $total 个 Profile。" else "", retryable = true)
            return
        }
        VoiceTiming.mark("profile.fallback to=" + next.id.take(8))
        SettingsStore.activate(this, next.id)
        Toast.makeText(this, "「${active?.name ?: "当前 Profile"}」不可用，已切换到「${next.name}」", Toast.LENGTH_LONG).show()
        openFrontend()
    }

    private fun recoverDraft(proxy: JavaScriptReplyProxy) {
        require(resumed) { "请返回前台后恢复录音" }
        val profile = SettingsStore.activeId(this)
        require(!CaptureDelivery.shared.isSending(profile)) { "录音仍在提交，请等待结果，不要重复发送" }
        val draft = DraftStore.load(this, profile) ?: return
        val generation = pageGeneration
        fun current() = resumed && generation == pageGeneration && profile == SettingsStore.activeId(this) &&
            !CaptureDelivery.shared.isSending(profile) && DraftStore.load(this, profile)?.id == draft.id
        fun deliver() {
            if (current()) send(proxy, JSONObject().put("type", "draft").put("draft", draft.json()))
        }
        if (draft.delivery == DraftDelivery.UNCONFIRMED) {
            AlertDialog.Builder(this).setTitle("发送结果未确认")
                .setMessage("请先查看原 Profile 的会话列表，避免重复执行。确认已发送可清除本地录音（不删除服务器会话）；确认未发送可填入文字，填入不会自动发送。")
                .setNegativeButton("稍后核对", null)
                .setNeutralButton("已发送，清除") { _, _ ->
                    if (current()) runCatching {
                        if (DraftStore.clear(this, draft.id, profile)) send(proxy, JSONObject().put("type", "draftCleared").put("id", draft.id))
                    }.onFailure { Toast.makeText(this, "本地录音清理失败，请稍后重试", Toast.LENGTH_LONG).show() }
                }
                .setPositiveButton("未发送，填入") { _, _ -> deliver() }.show()
        } else deliver()
    }
    private fun state() = JSONObject().put("type","state").put("draft",DraftStore.load(this)?.json() ?: JSONObject.NULL)
        .put("profileId",SettingsStore.activeId(this)).put("profileName",SettingsStore.active(this)?.name.orEmpty()).put("defaultCwd",SettingsStore.cwd(this)).put("recording",recording).put("bridgeVersion",1)
    private fun send(proxy: JavaScriptReplyProxy, value: JSONObject): Boolean = runCatching { proxy.postMessage(value.toString()) }.isSuccess
    private fun handle(j: JSONObject, proxy: JavaScriptReplyProxy) {
        require(connection == configuredConnection()) { "Profile 已改变，请重新连接" }
        when (j.getString("type")) {
            "getState" -> { send(proxy,state()); deliverHandoff() }
            "notify" -> Toast.makeText(this,Draft.field(j,"message",500),Toast.LENGTH_LONG).show()
            "openSettings" -> { require(resumed && !recording); startActivityForResult(Intent(this, SettingsActivity::class.java).putExtra("mayChangeConnection",j.optBoolean("mayChangeConnection",false)),72) }
            "rememberTarget" -> { require(resumed); SettingsStore.rememberTarget(this,Draft.field(j,"cwd",4096,true)) }
            "recoverDraft" -> recoverDraft(proxy)
            // 统一发送信号（overlay fetch 包装器识别 {type:"prompt"} 成功后上报）：
            // 若消息源自注入的录音且文本已被手改，diff 学同音/近音映射
            "sent" -> {
                // A foreground submission may finish after onPause. Origin/profile/generation were checked by the listener.
                val text = Draft.field(j, "text", 100000, true)
                if (j.has("original") && !j.isNull("original")) {
                    val original = Draft.field(j, "original", 100000, true)
                    if (original.isNotBlank() && original != text) LearningPipeline.learnEdit(this, original, text)
                }
            }
            "copySessionId" -> {
                val id = Draft.field(j, "id", 256)
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("session", id))
                Toast.makeText(this, "已复制 Session ID：$id", Toast.LENGTH_SHORT).show()
            }
            "clearDraft" -> { require(resumed); require(!CaptureDelivery.shared.isSending(SettingsStore.activeId(this))) { "录音仍在提交" }; val id = Draft.field(j,"id",128); if (DraftStore.clear(this,id)) send(proxy,JSONObject().put("type","draftCleared").put("id",id)) }
            "startRecording" -> {
                require(resumed && !recording) { "录音已开始或页面不在前台" }
                require(!CaptureDelivery.shared.isSending) { "上一条仍在提交，请稍后再录音" }
                require(DraftStore.load(this) == null) { "请先从侧栏恢复或核对上一条录音" }
                val cwd = Draft.field(j,"cwd",4096,true); val mode = VoicePolicy.mode(Draft.field(j,"mode",16))
                val session = if (j.has("sessionId") && !j.isNull("sessionId")) Draft.field(j,"sessionId",1024) else null
                recordingConnection = connection
                recording = true
                startActivityForResult(Intent(this,RecordingActivity::class.java).putExtra("cwd",cwd).putExtra("mode",mode).putExtra("sessionId",session)
                    .putExtra("profileId",SettingsStore.activeId(this)),71)
            }
            else -> error("未知语音桥请求")
        }
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (requestCode == 73) { fileChooser.receive(resultCode,data); return }
        if (requestCode == 72) {
            // onResume reloads only when connection settings changed, not for permission/vocabulary/cwd edits.
            profileFallback.reset() // 设置页可能修复了连接，回退轮次重新计
            if (connection == configuredConnection()) reply?.let { send(it,state()) }
            return
        }
        if (requestCode == 71) {
            recording = false
            VoiceTiming.mark("recording.activity.result")
            if (resultCode == RESULT_OK && recordingConnection == configuredConnection()) {
                intent.putExtra(EXTRA_DRAFT_HANDOFF,true)
                handoff.request(SettingsStore.activeId(this))
                // onActivityResult normally precedes onResume; wait for the retained page to be active.
                deliverHandoff()
            } else reply?.let { send(it,state()) }
        }
    }
    override fun onBackPressed() { if (web?.canGoBack() == true) web?.goBack() else super.onBackPressed() }
    override fun onDestroy() { fileChooser.cancel(); VoiceTiming.mark("main.destroy"); pageGeneration++; reply = null; web?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }; io.shutdown(); super.onDestroy() }
    companion object {
        const val EXTRA_DRAFT_HANDOFF = "voice_draft_handoff"
        const val EXTRA_TARGET_SESSION = "voice_target_session"
        const val EXTRA_TARGET_PROFILE = "voice_target_profile"
        fun draftIntent(context: android.content.Context): Intent = Intent(context,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_DRAFT_HANDOFF,true)
    }
}
