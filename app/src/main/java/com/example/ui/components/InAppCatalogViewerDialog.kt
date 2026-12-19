package com.example.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.archive.ComicMetadataParser
import com.example.data.remote.NetworkModule
import com.example.data.repository.WebSiteDownloadRequest
import kotlinx.coroutines.delay

/**
 * Safe in-app HTTPS catalog browser & online reader for comic/manga platforms.
 * Intercepts .cbz, .cbr, .pdf, .zip, .rar, .epub, and .mobi download links and sends them
 * directly into QuadriBox's dedicated `Downloads dos Sites` folder without interrupting reading.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InAppCatalogViewerDialog(
    title: String,
    initialUrl: String,
    onInterceptArchiveUrl: (WebSiteDownloadRequest) -> Unit,
    onDismiss: () -> Unit
) {
    val safeInitialUrl = remember(initialUrl) {
        if (NetworkModule.isSafeHttpsUrl(initialUrl)) initialUrl else "https://archive.org/details/comics"
    }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentUrl by remember { mutableStateOf(safeInitialUrl) }
    var currentHost by remember { mutableStateOf(Uri.parse(safeInitialUrl).host.orEmpty()) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var downloadBannerMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(downloadBannerMessage) {
        if (downloadBannerMessage != null) {
            delay(4000L)
            downloadBannerMessage = null
        }
    }

    fun dispatchSiteDownload(
        url: String,
        suggestedName: String? = null,
        referer: String? = null,
        userAgent: String? = null
    ) {
        val cookieHeader = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        val cleanName = suggestedName?.takeIf { it.isNotBlank() }
        val displayTitle = cleanName ?: Uri.parse(url).lastPathSegment ?: "HQ do site"
        downloadBannerMessage = "Baixando \"$displayTitle\" direto para pasta Downloads dos Sites…"
        onInterceptArchiveUrl(
            WebSiteDownloadRequest(
                url = url,
                siteName = title,
                suggestedFileName = cleanName,
                cookieHeader = cookieHeader,
                refererUrl = referer,
                userAgent = userAgent
            )
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler {
            val wv = webViewRef
            if (wv != null && wv.canGoBack()) {
                wv.goBack()
            } else {
                onDismiss()
            }
        }

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier.testTag("inapp_browser_close")
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Fechar navegador interno")
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.height(12.dp)
                                    )
                                    Text(
                                        text = currentHost.ifBlank { currentUrl },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            IconButton(
                                onClick = { webViewRef?.goBack() },
                                enabled = canGoBack
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar página")
                            }
                            IconButton(
                                onClick = { webViewRef?.goForward() },
                                enabled = canGoForward
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Avançar página")
                            }
                            IconButton(
                                onClick = { webViewRef?.reload() }
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "Recarregar página")
                            }
                        }

                        if (isLoading && loadProgress in 1..99) {
                            LinearProgressIndicator(
                                progress = { loadProgress / 100f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                            )
                        }

                        AnimatedVisibility(visible = downloadBannerMessage != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CloudDownload,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = downloadBannerMessage.orEmpty(),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("inapp_catalog_webview"),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                CookieManager.getInstance().setAcceptCookie(true)
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                settings.builtInZoomControls = true
                                settings.displayZoomControls = false
                                settings.useWideViewPort = true
                                settings.loadWithOverviewMode = true

                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        loadProgress = newProgress
                                        isLoading = newProgress < 100
                                    }
                                }

                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val targetUrl = request?.url?.toString().orEmpty()
                                        if (!NetworkModule.isSafeHttpsUrl(targetUrl)) {
                                            return true
                                        }
                                        if (isDirectComicDownloadUrl(targetUrl)) {
                                            dispatchSiteDownload(
                                                url = targetUrl,
                                                suggestedName = Uri.parse(targetUrl).lastPathSegment,
                                                referer = view?.url,
                                                userAgent = view?.settings?.userAgentString
                                            )
                                            return true
                                        }
                                        return false
                                    }

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        if (!url.isNullOrBlank()) {
                                            currentUrl = url
                                            currentHost = Uri.parse(url).host.orEmpty()
                                        }
                                        isLoading = true
                                        canGoBack = view?.canGoBack() == true
                                        canGoForward = view?.canGoForward() == true
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        isLoading = false
                                        canGoBack = view?.canGoBack() == true
                                        canGoForward = view?.canGoForward() == true
                                    }
                                }

                                setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                                    if (!NetworkModule.isSafeHttpsUrl(url)) return@setDownloadListener
                                    val guessedFileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
                                    val lowerMime = mimeType.orEmpty().lowercase()
                                    val looksLikeSupportedComic = isDirectComicDownloadUrl(url) ||
                                        ComicMetadataParser.extractFormatFromNameOrMime(guessedFileName, mimeType) != null ||
                                        lowerMime.contains("pdf") ||
                                        lowerMime.contains("comicbook") ||
                                        lowerMime.contains("zip") ||
                                        lowerMime.contains("rar") ||
                                        lowerMime.contains("epub") ||
                                        lowerMime.contains("mobi") ||
                                        (lowerMime == "application/octet-stream" && contentDisposition.orEmpty().contains("attachment", ignoreCase = true))

                                    if (looksLikeSupportedComic) {
                                        dispatchSiteDownload(
                                            url = url,
                                            suggestedName = guessedFileName,
                                            referer = currentUrl,
                                            userAgent = userAgent
                                        )
                                    }
                                }

                                loadUrl(safeInitialUrl)
                                webViewRef = this
                            }
                        }
                    )
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.stopLoading()
            webViewRef?.destroy()
            webViewRef = null
        }
    }
}

private fun isDirectComicDownloadUrl(url: String): Boolean {
    val cleanPath = url.substringBefore('?').substringBefore('#').lowercase()
    return cleanPath.endsWith(".cbz") ||
        cleanPath.endsWith(".cbr") ||
        cleanPath.endsWith(".pdf") ||
        cleanPath.endsWith(".zip") ||
        cleanPath.endsWith(".rar") ||
        cleanPath.endsWith(".epub") ||
        cleanPath.endsWith(".mobi") ||
        cleanPath.endsWith(".azw3")
}
