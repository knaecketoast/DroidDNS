package io.droiddns.app

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun Console(close: () -> Unit) {
    Column(Modifier.safeDrawingPadding().fillMaxSize()) {
        TextButton(close) { Text("‹  "+appString(R.string.close)) }
        val available = remember {
            runCatching { WebView.getCurrentWebViewPackage() != null }.getOrDefault(false)
        }
        if (!available) {
            Text(appString(R.string.web_unavailable), Modifier.padding(16.dp))
            return@Column
        }
        AndroidView(factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.setSupportMultipleWindows(false)
                webViewClient = object: WebViewClient() {
                    private fun allowed(uri: Uri) = uri.scheme=="http" && uri.host=="127.0.0.1" &&
                        uri.port==8080 && uri.userInfo==null
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = !allowed(request.url)
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                        if (allowed(request.url)) null else WebResourceResponse("text/plain","utf-8",403,"Blocked", emptyMap(),null)
                }
                loadUrl("http://127.0.0.1:8080/")
            }
        },modifier=Modifier.fillMaxSize(),onRelease={it.stopLoading();it.destroy()})
    }
}
