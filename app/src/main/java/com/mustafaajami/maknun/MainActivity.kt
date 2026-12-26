package com.mustafaajami.maknun

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import androidx.webkit.WebViewAssetLoader
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private val pendingControllerActions = mutableListOf<(MediaController) -> Unit>()
    private var notificationPermissionRequested = false
    private val downloadExecutor = Executors.newSingleThreadExecutor()
    private val isCachingSurah = AtomicBoolean(false)

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        filePathCallback?.onReceiveValue(uris)
        filePathCallback = null
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Keep screen on while reading the Mushaf (screen can still be locked manually for background audio)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        webView = WebView(this)
        setContentView(webView)

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            allowFileAccess = false
            allowContentAccess = true
            useWideViewPort = true
            loadWithOverviewMode = true
            textZoom = 100
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
        }

        webView.addJavascriptInterface(AudioBridge(), "AndroidAudio")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                return assetLoader.shouldInterceptRequest(request.url)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val host = request.url.host ?: return false
                if (host == "appassets.androidplatform.net") return false
                startActivity(Intent(Intent.ACTION_VIEW, request.url))
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                pushAudioStateToWeb()
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = fileChooserParams?.let { filePathCallback }
                val intent = fileChooserParams?.createIntent() ?: return false
                return try {
                    fileChooserLauncher.launch(intent)
                    true
                } catch (_: Exception) {
                    this@MainActivity.filePathCallback = null
                    false
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript(
                    "(function(){var d=document.getElementById('duaModal');if(d&&d.classList.contains('open')){d.click();return '1';}" +
                        "if(document.body.classList.contains('side-open')){document.getElementById('scrim').click();return '1';}" +
                        "var s=document.getElementById('sheet');if(s&&s.classList.contains('open')){document.getElementById('shClose').click();return '1';}" +
                        "return '0';})()"
                ) { res ->
                    if (res != "\"1\"") {
                        if (webView.canGoBack()) webView.goBack()
                        else finish()
                    }
                }
            }
        })

        webView.loadUrl("https://appassets.androidplatform.net/assets/index.html")
    }

    override fun onStart() {
        super.onStart()
        connectMediaController()
    }

    override fun onStop() {
        disconnectMediaController()
        super.onStop()
    }

    override fun onDestroy() {
        downloadExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun connectMediaController() {
        if (controllerFuture != null) return
        val sessionToken = SessionToken(this, ComponentName(this, RecitationService::class.java))
        val future = MediaController.Builder(this, sessionToken)
            .setListener(controllerSessionListener)
            .buildAsync()
        controllerFuture = future
        future.addListener(
            {
                try {
                    val controller = future.get()
                    mediaController = controller
                    controller.addListener(controllerPlayerListener)
                    val queued = pendingControllerActions.toList()
                    pendingControllerActions.clear()
                    queued.forEach { it(controller) }
                    pushAudioStateToWeb()
                } catch (_: Exception) {
                    pendingControllerActions.clear()
                }
            },
            ContextCompat.getMainExecutor(this)
        )
    }

    private fun disconnectMediaController() {
        mediaController?.removeListener(controllerPlayerListener)
        mediaController = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        pendingControllerActions.clear()
    }

    private fun withController(action: (MediaController) -> Unit) {
        runOnUiThread {
            val controller = mediaController
            if (controller != null) {
                action(controller)
            } else {
                pendingControllerActions.add(action)
                connectMediaController()
            }
        }
    }

    private fun ensureNotificationPermission() {
        if (notificationPermissionRequested) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionRequested = true
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private val controllerSessionListener = object : MediaController.Listener {
        override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
            pushAudioStateToWeb()
        }

        override fun onCustomCommand(
            controller: MediaController,
            command: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            if (command.customAction == RecitationService.EVENT_ERROR) {
                runOnUiThread {
                    webView.evaluateJavascript(
                        "window.__nativeAudioError && window.__nativeAudioError();",
                        null
                    )
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private val controllerPlayerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            pushAudioStateToWeb()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            pushAudioStateToWeb()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            pushAudioStateToWeb()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            pushAudioStateToWeb()
        }
    }

    @OptIn(UnstableApi::class)
    private fun pushAudioStateToWeb() {
        runOnUiThread {
            val controller = mediaController ?: return@runOnUiThread
            val hasMedia = controller.mediaItemCount > 0 &&
                controller.playbackState != Player.STATE_IDLE &&
                controller.playbackState != Player.STATE_ENDED

            val stateStr = when {
                !hasMedia -> "idle"
                controller.playWhenReady -> "playing"
                else -> "paused"
            }

            val itemExtras = controller.currentMediaItem?.mediaMetadata?.extras
            val sessionExtras = controller.sessionExtras
            val s = itemExtras?.getInt(RecitationService.EXTRA_SURAH, 0)?.takeIf { it > 0 }
                ?: sessionExtras.getInt(RecitationService.EXTRA_SURAH, 0)
            val a = itemExtras?.getInt(RecitationService.EXTRA_AYAH, 0)?.takeIf { it > 0 }
                ?: sessionExtras.getInt(RecitationService.EXTRA_AYAH, 0)
            val mode = itemExtras?.getString(RecitationService.EXTRA_MODE)
                ?: sessionExtras.getString(RecitationService.EXTRA_MODE)
                ?: "run"
            val reciter = itemExtras?.getString(RecitationService.EXTRA_RECITER)
                ?: sessionExtras.getString(RecitationService.EXTRA_RECITER)
                ?: ""
            val rep = sessionExtras.getInt(
                RecitationService.EXTRA_REPEAT,
                itemExtras?.getInt(RecitationService.EXTRA_REPEAT, 1) ?: 1
            ).coerceIn(1, 3)
            val repScope = sessionExtras.getString(RecitationService.EXTRA_REPEAT_SCOPE)
                ?: itemExtras?.getString(RecitationService.EXTRA_REPEAT_SCOPE)
                ?: RecitationService.SCOPE_AYAH

            val modeJs = JSONObject.quote(mode)
            val stateJs = JSONObject.quote(stateStr)
            val reciterJs = JSONObject.quote(reciter)
            val scopeJs = JSONObject.quote(repScope)
            webView.evaluateJavascript(
                "window.__nativeAudioSync && window.__nativeAudioSync($s,$a,$modeJs,$stateJs,$rep,$scopeJs,$reciterJs);",
                null
            )
        }
    }

    private inner class AudioBridge {
        @JavascriptInterface
        fun setPages(pagesCsv: String) {
            QuranMeta.setPageStarts(this@MainActivity, pagesCsv)
        }

        @JavascriptInterface
        fun play(surah: Int, ayah: Int, mode: String, reciter: String, rep: Int, repScope: String) {
            runOnUiThread { ensureNotificationPermission() }
            val args = Bundle().apply {
                putInt(RecitationService.EXTRA_SURAH, surah)
                putInt(RecitationService.EXTRA_AYAH, ayah)
                putString(RecitationService.EXTRA_MODE, mode)
                putString(RecitationService.EXTRA_RECITER, reciter)
                putInt(RecitationService.EXTRA_REPEAT, rep.coerceIn(1, 3))
                putString(RecitationService.EXTRA_REPEAT_SCOPE, repScope)
            }
            withController { controller ->
                controller.sendCustomCommand(
                    SessionCommand(RecitationService.CMD_PLAY, Bundle.EMPTY),
                    args
                )
            }
        }

        @JavascriptInterface
        fun togglePause() {
            withController { controller ->
                if (controller.playWhenReady) controller.pause() else controller.play()
            }
        }

        @JavascriptInterface
        fun stop() {
            withController { controller ->
                controller.sendCustomCommand(
                    SessionCommand(RecitationService.CMD_STOP, Bundle.EMPTY),
                    Bundle.EMPTY
                )
            }
        }

        @JavascriptInterface
        fun step(dir: Int) {
            withController { controller ->
                if (dir > 0) controller.seekToNext() else controller.seekToPrevious()
            }
        }

        @JavascriptInterface
        fun setReciter(reciter: String) {
            val args = Bundle().apply {
                putString(RecitationService.EXTRA_RECITER, reciter)
            }
            withController { controller ->
                controller.sendCustomCommand(
                    SessionCommand(RecitationService.CMD_SET_RECITER, Bundle.EMPTY),
                    args
                )
            }
        }

        @JavascriptInterface
        fun setRepeat(rep: Int, repScope: String) {
            val args = Bundle().apply {
                putInt(RecitationService.EXTRA_REPEAT, rep.coerceIn(1, 3))
                putString(RecitationService.EXTRA_REPEAT_SCOPE, repScope)
            }
            withController { controller ->
                controller.sendCustomCommand(
                    SessionCommand(RecitationService.CMD_SET_REPEAT, Bundle.EMPTY),
                    args
                )
            }
        }

        @JavascriptInterface
        fun requestSync() {
            pushAudioStateToWeb()
        }

        @JavascriptInterface
        fun cacheSurah(reciter: String, surah: Int) {
            if (surah !in 1..114) return
            if (!isCachingSurah.compareAndSet(false, true)) return
            val count = QuranMeta.surahCount(surah)
            downloadExecutor.execute {
                var ok = 0
                try {
                    for (a in 1..count) {
                        runOnUiThread {
                            webView.evaluateJavascript(
                                "window.__nativeCacheProgress && window.__nativeCacheProgress($a,$count);",
                                null
                            )
                        }
                        val target = QuranMeta.cachedAudioFile(this@MainActivity, reciter, surah, a)
                        if (target.exists() && target.length() > 0L) {
                            ok++
                            continue
                        }
                        target.parentFile?.mkdirs()
                        val temp = File(target.parentFile, "${target.name}.part")
                        var conn: HttpURLConnection? = null
                        try {
                            conn = (URL(QuranMeta.audioUrl(reciter, surah, a)).openConnection() as HttpURLConnection).apply {
                                connectTimeout = 15000
                                readTimeout = 20000
                                instanceFollowRedirects = true
                            }
                            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                                conn.inputStream.use { input ->
                                    FileOutputStream(temp).use { output ->
                                        input.copyTo(output)
                                    }
                                }
                                if (temp.length() > 0L) {
                                    if (target.exists()) target.delete()
                                    temp.renameTo(target)
                                    ok++
                                } else {
                                    temp.delete()
                                }
                            } else {
                                temp.delete()
                            }
                        } catch (_: Exception) {
                            temp.delete()
                        } finally {
                            conn?.disconnect()
                        }
                    }
                } finally {
                    isCachingSurah.set(false)
                    runOnUiThread {
                        webView.evaluateJavascript(
                            "window.__nativeCacheDone && window.__nativeCacheDone($surah,$ok,$count);",
                            null
                        )
                    }
                }
            }
        }
    }
}
