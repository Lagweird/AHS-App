package org.americanheritageschool.app.web

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.auth.user.UserSession
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.americanheritageschool.app.core.AppJson
import org.americanheritageschool.app.core.Config
import org.americanheritageschool.app.core.auth
import org.americanheritageschool.app.ui.Ahs
import org.americanheritageschool.app.ui.AhsTopBar
import org.americanheritageschool.app.ui.EmptyState
import org.americanheritageschool.app.ui.LocalSession
import org.americanheritageschool.app.ui.openExternal
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Opens a portal page that isn't native yet, already signed in.
 *
 * supabase-js keeps its session in localStorage under `sb-<ref>-auth-token`.
 * Before any page script runs we write the app's session there (unless the
 * page already holds a newer one), plus the selected campus. When the page
 * refreshes its token we copy the newer session back to the app, so the two
 * never fight over a rotated refresh token. Same contract as the iOS app.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebToolScreen(url: String, title: String, onBack: () -> Unit) {
    val session = LocalSession.current
    val c = Ahs.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var bootstrap by remember { mutableStateOf<String?>(null) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var canGoBack by remember { mutableStateOf(false) }

    // <input type="file"> — tickets, contracts, project files, plan documents.
    var pendingUpload by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        val uris: Array<Uri>? = if (result.resultCode != Activity.RESULT_OK) null else {
            val clip = data?.clipData
            if (clip != null) Array(clip.itemCount) { clip.getItemAt(it).uri }
            else WebChromeClient.FileChooserParams.parseResult(result.resultCode, data)
        }
        pendingUpload?.onReceiveValue(uris)
        pendingUpload = null
    }

    LaunchedEffect(url) { bootstrap = bootstrapScript(session.effectiveCampus) }

    BackHandler(enabled = canGoBack) { webView?.goBack() }

    Scaffold(
        topBar = {
            AhsTopBar(title, onBack = onBack, actions = {
                IconButton(onClick = { error = null; webView?.reload() }) { Icon(Icons.Outlined.Refresh, contentDescription = "Reload") }
                IconButton(onClick = { context.openExternal(webView?.url ?: url) }) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Open in browser")
                }
            })
        },
        containerColor = c.surfaceBase,
    ) { pad ->
        Box(
            Modifier
                .padding(pad)
                .consumeWindowInsets(pad)
                .navigationBarsPadding()
                .imePadding()
                .fillMaxSize(),
        ) {
            val script = bootstrap
            if (script != null) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            setBackgroundColor(android.graphics.Color.TRANSPARENT)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = true

                            val origins = setOf(Config.WEB_ORIGIN)
                            val earlyInject = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
                            if (earlyInject) WebViewCompat.addDocumentStartJavaScript(this, script, origins)
                            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                                WebViewCompat.addWebMessageListener(this, "ahsSession", origins) { _, message, _, isMainFrame, _ ->
                                    val json = message.data
                                    if (isMainFrame && json != null) scope.launch { adoptWebSession(json) }
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView, pageUrl: String?, favicon: Bitmap?) {
                                    error = null
                                    // Older WebViews can't inject at document start; this is the closest.
                                    if (!earlyInject && pageUrl?.toUri()?.host == Config.webHost) view.evaluateJavascript(script, null)
                                }

                                override fun doUpdateVisitedHistory(view: WebView, u: String?, isReload: Boolean) {
                                    canGoBack = view.canGoBack()
                                }

                                override fun onReceivedError(view: WebView, request: WebResourceRequest, err: WebResourceError) {
                                    if (request.isForMainFrame) error = err.description?.toString() ?: "The page couldn't be loaded."
                                }

                                /** Portal pages stay here; mail, phone and other sites go to their apps. */
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val target = request.url
                                    val scheme = target.scheme?.lowercase().orEmpty()
                                    if (scheme in setOf("about", "blob", "data", "javascript")) return false
                                    if (target.host == Config.webHost || target.host == Config.supabaseHost) return false
                                    if (!request.isForMainFrame) return false
                                    context.openExternal(target.toString())
                                    return true
                                }
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }

                                // alert()/confirm()/prompt(): the base class shows the
                                // standard dialogs, so "Delete…?" confirmations work.

                                override fun onShowFileChooser(
                                    view: WebView,
                                    callback: ValueCallback<Array<Uri>>,
                                    params: FileChooserParams,
                                ): Boolean {
                                    pendingUpload?.onReceiveValue(null)
                                    pendingUpload = callback
                                    return try {
                                        val intent = params.createIntent()
                                        if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                                            intent.putExtra(android.content.Intent.EXTRA_ALLOW_MULTIPLE, true)
                                        }
                                        chooser.launch(intent)
                                        true
                                    } catch (_: Exception) {
                                        pendingUpload = null
                                        false
                                    }
                                }
                            }

                            setDownloadListener { downloadUrl, _, _, _, _ ->
                                if (downloadUrl.startsWith("http")) {
                                    context.openExternal(downloadUrl)
                                } else {
                                    Toast.makeText(
                                        ctx, "This download isn't available in the app yet. Open the page in your browser to save it.",
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                            }

                            loadUrl(url)
                            webView = this
                        }
                    },
                    onRelease = { it.destroy() },
                )
            }

            if (progress in 1..99 && error == null) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.align(Alignment.TopCenter))
            }

            error?.let { message ->
                Box(Modifier.fillMaxSize().background(c.surfaceBase).padding(16.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        EmptyState(Icons.Outlined.WifiOff, "Couldn't load this page", message)
                        Button(onClick = { error = null; webView?.reload() }, modifier = Modifier.padding(top = 12.dp)) {
                            androidx.compose.material3.Text("Try again")
                        }
                    }
                }
            }
        }
    }
}

/** Builds the document-start script with a fresh copy of the app's session. */
private suspend fun bootstrapScript(campus: String): String {
    var current = auth.currentSessionOrNull()
    if (current != null && current.expiresAt < Clock.System.now() + 60.seconds) {
        runCatching { auth.refreshCurrentSession() }
        current = auth.currentSessionOrNull()
    }
    val sessionJson = current?.let { s ->
        buildJsonObject {
            put("access_token", s.accessToken)
            put("refresh_token", s.refreshToken)
            put("expires_in", s.expiresIn)
            put("expires_at", s.expiresAt.epochSeconds)
            put("token_type", s.tokenType)
            s.user?.let { put("user", AppJson.encodeToJsonElement(UserInfo.serializer(), it)) }
        }.toString()
    } ?: "null"

    // Hide the web topbar (campus picker, bell, account menu, hamburger):
    // the app provides those natively.
    return """
        (function(){
          var KEY = ${jsString(Config.webSessionStorageKey)};
          var incoming = $sessionJson;
          try {
            var existing = JSON.parse(localStorage.getItem(KEY) || 'null');
            if (incoming && (!existing || (existing.expires_at || 0) < (incoming.expires_at || 0))) {
              localStorage.setItem(KEY, JSON.stringify(incoming));
            }
            localStorage.setItem('ahs_selected_campus', ${jsString(campus)});
          } catch (e) {}
          var set = Storage.prototype.setItem;
          Storage.prototype.setItem = function(k, v) {
            set.apply(this, arguments);
            if (k === KEY && window.ahsSession) {
              try { window.ahsSession.postMessage(v); } catch (e) {}
            }
          };
          var css = function(){
            var s = document.createElement('style');
            s.textContent = 'header.app-topbar-glass{display:none!important}';
            (document.head || document.documentElement).appendChild(s);
          };
          if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', css); else css();
        })();
    """.trimIndent()
}

/** Receives the page's session after supabase-js refreshes it; keeps whichever is newer. */
private suspend fun adoptWebSession(json: String) {
    val obj: JsonObject = runCatching { AppJson.parseToJsonElement(json).jsonObject }.getOrNull() ?: return
    val access = obj["access_token"]?.jsonPrimitive?.content ?: return
    val refresh = obj["refresh_token"]?.jsonPrimitive?.content ?: return
    val expiresAt = runCatching { obj["expires_at"]!!.jsonPrimitive.long }.getOrNull() ?: return
    val mine = auth.currentSessionOrNull()?.expiresAt?.epochSeconds ?: 0
    if (expiresAt <= mine) return
    val user = obj["user"]?.let { runCatching { AppJson.decodeFromJsonElement(UserInfo.serializer(), it) }.getOrNull() }
    val expiresIn = runCatching { obj["expires_in"]!!.jsonPrimitive.long }.getOrDefault(3600)
    runCatching {
        auth.importSession(
            UserSession(
                accessToken = access,
                refreshToken = refresh,
                expiresIn = expiresIn,
                tokenType = obj["token_type"]?.jsonPrimitive?.content ?: "bearer",
                user = user ?: auth.currentUserOrNull(),
                expiresAt = Instant.fromEpochSeconds(expiresAt),
            ),
        )
    }
}

private fun jsString(s: String): String = kotlinx.serialization.json.JsonPrimitive(s).toString()
