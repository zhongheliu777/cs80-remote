package com.cs80.remote

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast

/** 内嵌面板的拖拽编辑器：复用浏览器那套 gridstack，手机触摸直接拖拽组件。 */
class EditorActivity : Activity() {

    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra("url") ?: run {
            Toast.makeText(this, "没有地址", Toast.LENGTH_SHORT).show()
            finish(); return
        }

        web = WebView(this).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                cacheMode = WebSettings.LOAD_NO_CACHE
                // 让 gridstack 的触摸拖拽生效：不拦截触摸、支持多指缩放由页面自己管
                setSupportMultipleWindows(false)
                javaScriptCanOpenWindowsAutomatically = false
                userAgentString = "$userAgentString CS80Remote/1.2"
            }
            webViewClient = object : WebViewClient() {
                override fun onReceivedError(
                    view: WebView?, errorCode: Int, description: String?, failingUrl: String?
                ) {
                    Toast.makeText(this@EditorActivity, "加载失败：$description", Toast.LENGTH_LONG).show()
                }
            }
            webChromeClient = WebChromeClient()
        }
        setContentView(web)
        title = "编辑显示页面（拖动组件）"
        web.loadUrl(url)
    }

    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}
