package com.jeffarese.rexmobile.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jeffarese.rexmobile.rex.RemoteFiles
import com.jeffarese.rexmobile.terminal.RemoteTerminal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

private val LOCALHOST_URL = Regex("""^(https?://)(localhost|127\.0\.0\.1|\[::1])(:[0-9]+)?(/.*)?$""", RegexOption.IGNORE_CASE)
private val MEDIA_PATH_REGEX = Regex("""(?:/Users/|/tmp/|~/)[^\s<>"'`()\[\]─-╿]+\.(?:png|jpe?g|webp|gif|bmp|mp4|mov|webm|mkv|mp3|wav|m4a|aac|ogg|flac)(?![A-Za-z0-9_])""", RegexOption.IGNORE_CASE)
private val MEDIA_PATH_CONT = Regex("""^[^\s<>"'`()\[\]─-╿]+""")
private val MEDIA_INDENT = charArrayOf(' ', '\t', '│', '⎿')

private val EINK_IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
internal val EINK_AV_EXTS = setOf("mp4", "mov", "webm", "mkv", "mp3", "wav", "m4a", "aac", "ogg", "flac")

private val previewHttp by lazy {
    OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
}

private const val STUDIO_LAN_MEDIA_HOST = "192.168.50.67"

/** Rewrite localhost/127.0.0.1 preview links to the LAN/EasyTier host (never Tailscale for :18790). */
internal fun rewriteLocalPreviewUrl(url: String, hostUrl: String?): String {
    val m = LOCALHOST_URL.matchEntire(url) ?: return url
    val port = m.groupValues[3]
    val remoteHost = hostUrl?.let { runCatching { Uri.parse(it).host }.getOrNull() }?.takeIf {
        it.isNotBlank() && !it.equals("localhost", ignoreCase = true) && it != "127.0.0.1"
    }
    val targetHost = if (port == ":18790") {
        if (remoteHost != null && (remoteHost.startsWith("192.168.") || remoteHost.startsWith("10."))) remoteHost
        else STUDIO_LAN_MEDIA_HOST
    } else {
        remoteHost ?: return url
    }
    val formattedHost = if (':' in targetHost && !targetHost.startsWith('[')) "[$targetHost]" else targetHost
    val scheme = m.groupValues[1]
    val path = m.groupValues[4]
    return "$scheme$formattedHost$port$path"
}

/** Media file paths visible in the terminal's text and scrollback, newest first. */
internal fun screenMediaPaths(terminal: RemoteTerminal, max: Int = 10): List<String> {
    val emu = terminal.session.emulator ?: return emptyList()
    val screen = emu.screen
    val text = screen.getSelectedText(0, -screen.activeTranscriptRows, emu.mColumns, emu.mRows, true, false)
    return findMediaPaths(text.lines(), emu.mColumns, max)
}

internal fun findMediaPaths(lines: List<String>, columns: Int, max: Int = 10): List<String> {
    val found = LinkedHashSet<String>()
    for ((i, line) in lines.withIndex()) {
        // Also stitch lines that may have wrapped a long path before the extension.
        val stitched = buildString {
            append(line.trimEnd())
            var row = i
            while (columns > 0 && row + 1 < lines.size) {
                val cur = lines[row].trimEnd()
                if (cur.isEmpty() || (cur.length % columns != 0 && cur.length % columns < columns - 4)) break
                val next = lines[row + 1].trimStart(*MEDIA_INDENT).trimEnd()
                val piece = MEDIA_PATH_CONT.find(next)?.value ?: break
                append(piece)
                row++
                if (piece.length != next.length) break
            }
        }
        for (m in MEDIA_PATH_REGEX.findAll(stitched)) {
            val clean = m.value.trimEnd('.', ',', ';', ':', '!', '?', '\'', '"')
            found -= clean
            found += clean
        }
    }
    return found.toList().asReversed().take(max)
}

private fun openInBrowserTab(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private sealed interface PreviewTarget {
    data class RemoteUrl(val originalUrl: String, val resolvedUrl: String) : PreviewTarget
    data class RemotePath(val path: String) : PreviewTarget
}

private sealed interface PreviewState {
    data object Loading : PreviewState
    data class ImageReady(val bitmap: Bitmap, val title: String, val openUrl: String?) : PreviewState
    data class VideoReady(val uri: Uri, val title: String, val openUrl: String?) : PreviewState
    data class Error(val message: String, val openUrl: String?) : PreviewState
}

/** Dialog listing terminal links (with localhost mapped to LAN/EasyTier) and detected media paths. */
@Composable
internal fun EinkLinksAndMediaDialog(
    links: List<String>,
    mediaPaths: List<String>,
    hostUrl: String?,
    remoteFiles: RemoteFiles?,
    context: Context,
    onDismiss: () -> Unit,
) {
    var activePreview by remember { mutableStateOf<PreviewTarget?>(null) }

    activePreview?.let { target ->
        EinkMediaPreviewDialog(
            target = target,
            remoteFiles = remoteFiles,
            context = context,
            onClose = { activePreview = null },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("預覽媒體與連結") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (links.isNotEmpty()) {
                    links.forEach { rawUrl ->
                        val mappedUrl = remember(rawUrl, hostUrl) { rewriteLocalPreviewUrl(rawUrl, hostUrl) }
                        val isRexPreview = rawUrl.contains(":18790/preview/") || mappedUrl.contains(":18790/preview/")
                        val display = if (isRexPreview) {
                            "Rex 媒體預覽 (${Uri.parse(mappedUrl).host}:${Uri.parse(mappedUrl).port})\n${mappedUrl.substringAfterLast('/')}"
                        } else {
                            mappedUrl.removePrefix("https://").removePrefix("http://")
                        }
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                if (isRexPreview || looksLikeMediaUrl(mappedUrl)) {
                                    activePreview = PreviewTarget.RemoteUrl(rawUrl, mappedUrl)
                                } else {
                                    onDismiss()
                                    openInBrowserTab(context, mappedUrl)
                                }
                            }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                if (isRexPreview || looksLikeMediaUrl(mappedUrl)) Icons.Outlined.PlayCircle else Icons.Outlined.Public,
                                contentDescription = null,
                                tint = Rex.text,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                display,
                                color = Rex.text,
                                fontSize = 14.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    onDismiss()
                                    openInBrowserTab(context, mappedUrl)
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, "新分頁打開", tint = Rex.textDim, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
                if (links.isNotEmpty() && mediaPaths.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 6.dp), color = Rex.divider)
                }
                if (mediaPaths.isNotEmpty()) {
                    Text("終端裡的媒體檔案", color = Rex.textFaint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    mediaPaths.forEach { path ->
                        val name = path.substringAfterLast('/')
                        val ext = name.substringAfterLast('.', "").lowercase()
                        val isImage = ext in EINK_IMAGE_EXTS
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = remoteFiles != null) {
                                activePreview = PreviewTarget.RemotePath(path)
                            }.padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                if (isImage) Icons.Outlined.Image else Icons.Outlined.PlayCircle,
                                contentDescription = null,
                                tint = Rex.text,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(name, color = Rex.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(path.substringBeforeLast('/'), color = Rex.textFaint, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("關閉") } },
    )
}

private fun looksLikeMediaUrl(url: String): Boolean {
    val clean = url.substringBefore('?').substringBefore('#')
    val ext = clean.substringAfterLast('.', "").lowercase()
    return ext in EINK_IMAGE_EXTS || ext in EINK_AV_EXTS
}

@Composable
private fun EinkMediaPreviewDialog(
    target: PreviewTarget,
    remoteFiles: RemoteFiles?,
    context: Context,
    onClose: () -> Unit,
) {
    var state by remember(target) { mutableStateOf<PreviewState>(PreviewState.Loading) }

    LaunchedEffect(target) {
        state = PreviewState.Loading
        state = when (target) {
            is PreviewTarget.RemoteUrl -> loadPreviewUrl(target.resolvedUrl, context)
            is PreviewTarget.RemotePath -> loadPreviewPath(target.path, remoteFiles, context)
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler(onBack = onClose)
        Column(Modifier.fillMaxSize().background(Rex.bg).statusBarsPadding()) {
            val title = when (val s = state) {
                is PreviewState.ImageReady -> s.title
                is PreviewState.VideoReady -> s.title
                else -> when (target) {
                    is PreviewTarget.RemoteUrl -> target.resolvedUrl.substringAfterLast('/')
                    is PreviewTarget.RemotePath -> target.path.substringAfterLast('/')
                }
            }
            val openUrl = when (val s = state) {
                is PreviewState.ImageReady -> s.openUrl
                is PreviewState.VideoReady -> s.openUrl
                is PreviewState.Error -> s.openUrl
                PreviewState.Loading -> (target as? PreviewTarget.RemoteUrl)?.resolvedUrl
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回終端", tint = Rex.text)
                }
                Text(
                    title,
                    color = Rex.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (openUrl != null) {
                    TextButton(onClick = { openInBrowserTab(context, openUrl) }) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Rex.text, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("新分頁", color = Rex.text, fontSize = 13.sp)
                    }
                }
            }
            HorizontalDivider(color = Rex.divider)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when (val s = state) {
                    PreviewState.Loading -> CircularProgressIndicator(Modifier.size(28.dp), color = Rex.accent, strokeWidth = 2.5.dp)
                    is PreviewState.ImageReady -> EinkZoomableImage(s.bitmap, s.title)
                    is PreviewState.VideoReady -> EinkVideoPlayer(
                        uri = s.uri,
                        onOpenExternal = s.openUrl?.let { url -> { openInBrowserTab(context, url) } },
                    )
                    is PreviewState.Error -> Column(
                        Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(s.message, color = Rex.text, fontSize = 14.sp)
                        if (s.openUrl != null) {
                            TextButton(onClick = { openInBrowserTab(context, s.openUrl) }) {
                                Text("改用瀏覽器新分頁打開", color = Rex.text, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun EinkZoomableImage(bitmap: Bitmap, name: String) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 8f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Box(
        Modifier.fillMaxSize().transformable(transform).background(Rex.bg),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            image, name, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
            },
        )
    }
}

@Composable
internal fun EinkVideoPlayer(uri: Uri, onOpenExternal: (() -> Unit)?) {
    var errorMsg by remember(uri) { mutableStateOf<String?>(null) }
    var videoRef by remember { mutableStateOf<VideoView?>(null) }

    DisposableEffect(uri) {
        onDispose {
            runCatching { videoRef?.stopPlayback() }
        }
    }

    if (errorMsg != null) {
        Column(
            Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(errorMsg!!, color = Rex.text, fontSize = 14.sp)
            if (onOpenExternal != null) {
                TextButton(onClick = onOpenExternal) {
                    Text("改用系統瀏覽器／播放器打開", color = Rex.text, fontWeight = FontWeight.Bold)
                }
            }
        }
        return
    }

    AndroidView(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        factory = { ctx ->
            FrameLayout(ctx).apply {
                val vv = VideoView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        Gravity.CENTER,
                    )
                    val mc = MediaController(ctx)
                    mc.setAnchorView(this)
                    setMediaController(mc)
                    setOnPreparedListener {
                        start()
                        mc.show(3000)
                    }
                    setOnErrorListener { _, what, extra ->
                        errorMsg = "內建播放器無法解碼此媒體（$what/$extra）"
                        true
                    }
                    setVideoURI(uri)
                }
                videoRef = vv
                addView(vv)
            }
        },
        update = { },
    )
}

private suspend fun loadPreviewUrl(url: String, context: Context): PreviewState = withContext(Dispatchers.IO) {
    try {
        val headReq = Request.Builder().url(url).head().build()
        val (finalUrl, contentType) = previewHttp.newCall(headReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                return@withContext PreviewState.Error("預覽服務回應 ${resp.code}：請確認 Mac 上的 rex_preview 服務已重啟且與手機在同一內網或 EasyTier。", url)
            }
            resp.request.url.toString() to resp.header("Content-Type").orEmpty().lowercase()
        }
        when {
            contentType.startsWith("image/") -> {
                val getReq = Request.Builder().url(finalUrl).get().build()
                val bytes = previewHttp.newCall(getReq).execute().use { r ->
                    if (!r.isSuccessful) return@withContext PreviewState.Error("讀取圖片失敗（${r.code}）", finalUrl)
                    r.body?.bytes() ?: return@withContext PreviewState.Error("圖片內容為空", finalUrl)
                }
                val bmp = decodeEinkBitmap(bytes) ?: return@withContext PreviewState.Error("無法解碼此圖片格式", finalUrl)
                PreviewState.ImageReady(bmp, "圖片預覽", finalUrl)
            }
            contentType.startsWith("video/") || contentType.startsWith("audio/") -> {
                PreviewState.VideoReady(Uri.parse(finalUrl), if (contentType.startsWith("audio/")) "音訊播放" else "影片播放", finalUrl)
            }
            else -> {
                openInBrowserTab(context, finalUrl)
                PreviewState.Error("已改用瀏覽器新分頁開啟此連結。", finalUrl)
            }
        }
    } catch (e: Exception) {
        PreviewState.Error("無法連線預覽服務：${e.message ?: "連線失敗"}", url)
    }
}

private suspend fun loadPreviewPath(path: String, remoteFiles: RemoteFiles?, context: Context): PreviewState = withContext(Dispatchers.IO) {
    val files = remoteFiles ?: return@withContext PreviewState.Error("目前連線未開啟遠端檔案通道", null)
    val name = path.substringAfterLast('/')
    val ext = name.substringAfterLast('.', "").lowercase()
    try {
        if (ext in EINK_IMAGE_EXTS) {
            val f = files.read(path, 20 * 1024 * 1024)
            if (f.truncated) return@withContext PreviewState.Error("圖片超過 20 MB，請改用 rex-media-link 串流預覽", null)
            val bmp = decodeEinkBitmap(f.bytes) ?: return@withContext PreviewState.Error("無法解碼圖片", null)
            PreviewState.ImageReady(bmp, name, null)
        } else {
            val f = files.read(path, 64 * 1024 * 1024)
            if (f.truncated) return@withContext PreviewState.Error("檔案超過 64 MB，建議透過 rex-media-link（18790 服務）串流播放", null)
            val dir = File(context.cacheDir, "eink_media").apply { mkdirs() }
            val out = File(dir, "media_${path.hashCode()}.$ext")
            out.writeBytes(f.bytes)
            PreviewState.VideoReady(Uri.fromFile(out), name, null)
        }
    } catch (e: Exception) {
        PreviewState.Error("讀取遠端媒體失敗：${e.message ?: "未知錯誤"}", null)
    }
}

private fun decodeEinkBitmap(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048 ||
        bounds.outWidth.toLong() * bounds.outHeight / (sample * sample) > 4_000_000
    ) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}
