package com.example.voiceassist

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView

/** Android picker bridge only. Pi Web retains attachment validation and upload behavior. */
class WebFileChooser(private val activity: Activity, private val requestCode: Int) : WebChromeClient() {
    private var pending: ValueCallback<Array<Uri>>? = null
    private var multiple = false

    override fun onShowFileChooser(webView: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
        cancel()
        pending = callback
        multiple = params.mode == FileChooserParams.MODE_OPEN_MULTIPLE
        return try {
            val intent = params.createIntent().apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivityForResult(intent, requestCode)
            true
        } catch (_: android.content.ActivityNotFoundException) {
            cancel()
            android.widget.Toast.makeText(activity,"没有可用的文件选择器",android.widget.Toast.LENGTH_SHORT).show()
            true
        }
    }

    fun receive(resultCode: Int, data: Intent?) {
        val callback = pending ?: return
        pending = null
        val picked = if (resultCode == Activity.RESULT_OK) {
            val clip = data?.clipData
            val candidates = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri }
                else listOfNotNull(data?.data)
            candidates.filter { it.scheme == "content" }.distinct().let { if (multiple) it else it.take(1) }
        } else emptyList()
        callback.onReceiveValue(picked.takeIf { it.isNotEmpty() }?.toTypedArray())
    }

    fun cancel() { val callback = pending; pending = null; callback?.onReceiveValue(null) }
}
