package com.ata.musicplayer

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executor

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    @Volatile private var pickedUris: List<Uri> = emptyList()

    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var pendingQueue: PendingQueue? = null
    private var pendingVolume = 0.8f
    private var pendingRepeatOne = false

    @Volatile private var stateSnapshot: String = JSONObject()
        .put("isPlaying", false)
        .put("positionMs", 0)
        .put("durationMs", 0)
        .put("currentIndex", -1)
        .put("playbackState", Player.STATE_IDLE)
        .toString()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { command -> mainHandler.post(command) }

    private data class PendingQueue(
        val items: List<MediaItem>,
        val startIndex: Int,
        val startPositionMs: Long,
        val autoPlay: Boolean
    )

    private val stateUpdater = object : Runnable {
        override fun run() {
            updatePlayerSnapshot()
            mainHandler.postDelayed(this, 300L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermissionIfNeeded()
        connectToPlaybackService()

        webView = WebView(this).apply {
            setBackgroundColor(android.graphics.Color.rgb(33, 33, 33))
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                allowContentAccess = true
                mediaPlaybackRequiresUserGesture = false
                setSupportZoom(false)
            }
            addJavascriptInterface(NativePlayerBridge(), "NativePlayer")
            webViewClient = WebViewClient()
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView,
                    filePathCallback: ValueCallback<Array<Uri>>,
                    fileChooserParams: FileChooserParams
                ): Boolean {
                    fileChooserCallback?.onReceiveValue(null)
                    fileChooserCallback = filePathCallback

                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "audio/*"
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                    }

                    return try {
                        startActivityForResult(intent, FILE_PICKER_REQUEST)
                        true
                    } catch (_: Exception) {
                        fileChooserCallback?.onReceiveValue(null)
                        fileChooserCallback = null
                        false
                    }
                }
            }
        }

        setContentView(webView)
        webView.loadUrl("file:///android_asset/index.html")
    }

    private fun connectToPlaybackService() {
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            try {
                val controller = future.get()
                mediaController = controller
                controller.volume = pendingVolume
                controller.repeatMode = if (pendingRepeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                pendingQueue?.let { applyQueue(it) }
                updatePlayerSnapshot()
            } catch (_: Exception) {
                // The WebView bridge remains safe; a later Activity recreation can reconnect.
            }
        }, mainExecutor)
    }

    private fun applyQueue(queue: PendingQueue) {
        val controller = mediaController ?: run {
            pendingQueue = queue
            return
        }
        if (queue.items.isEmpty()) {
            controller.clearMediaItems()
            pendingQueue = null
            return
        }

        val index = queue.startIndex.coerceIn(0, queue.items.lastIndex)
        controller.setMediaItems(queue.items, index, queue.startPositionMs.coerceAtLeast(0L))
        controller.repeatMode = if (pendingRepeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        controller.prepare()
        if (queue.autoPlay) controller.play() else controller.pause()
        pendingQueue = null
    }

    private fun updatePlayerSnapshot() {
        val player = mediaController
        val duration = player?.duration ?: C.TIME_UNSET
        stateSnapshot = JSONObject()
            .put("isPlaying", player?.isPlaying == true)
            .put("positionMs", (player?.currentPosition ?: 0L).coerceAtLeast(0L))
            .put("durationMs", if (duration == C.TIME_UNSET || duration < 0L) 0L else duration)
            .put("currentIndex", player?.currentMediaItemIndex ?: -1)
            .put("playbackState", player?.playbackState ?: Player.STATE_IDLE)
            .toString()
    }

    inner class NativePlayerBridge {
        @JavascriptInterface
        fun getPickedUris(): String = JSONArray(pickedUris.map { it.toString() }).toString()

        @JavascriptInterface
        fun setQueue(queueJson: String, startIndex: Int, startPositionMs: Long, autoPlay: Boolean) {
            val items = try {
                val array = JSONArray(queueJson)
                (0 until array.length()).map { index ->
                    val item = array.getJSONObject(index)
                    val uri = Uri.parse(item.getString("uri"))
                    val title = item.optString("title", "Unknown track")
                    val builder = MediaItem.Builder()
                        .setMediaId(uri.toString())
                        .setUri(uri)
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(title)
                                .setArtist("A.t.A. Music Player")
                                .build()
                        )
                    // SAF document URIs often hide the filename extension. Supplying
                    // the provider MIME type helps Media3 select the correct extractor.
                    val mimeType = contentResolver.getType(uri)
                    if (!mimeType.isNullOrBlank() && mimeType.startsWith("audio/")) {
                        builder.setMimeType(mimeType)
                    }
                    builder.build()
                }
            } catch (_: Exception) {
                emptyList()
            }

            mainHandler.post {
                val pending = PendingQueue(items, startIndex, startPositionMs, autoPlay)
                pendingQueue = pending
                applyQueue(pending)
                updatePlayerSnapshot()
            }
        }

        @JavascriptInterface
        fun playAt(index: Int) = mainHandler.post {
            mediaController?.let { player ->
                if (index in 0 until player.mediaItemCount) {
                    player.seekTo(index, 0L)
                    player.play()
                }
            }
        }

        @JavascriptInterface
        fun play() = mainHandler.post { mediaController?.play() }

        @JavascriptInterface
        fun pause() = mainHandler.post { mediaController?.pause() }

        @JavascriptInterface
        fun seekTo(positionMs: Long) = mainHandler.post {
            mediaController?.seekTo(positionMs.coerceAtLeast(0L))
        }

        @JavascriptInterface
        fun setVolume(volume: Float) = mainHandler.post {
            pendingVolume = volume.coerceIn(0f, 1f)
            mediaController?.volume = pendingVolume
        }

        @JavascriptInterface
        fun setRepeatOne(enabled: Boolean) = mainHandler.post {
            pendingRepeatOne = enabled
            mediaController?.repeatMode = if (enabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        }

        @JavascriptInterface
        fun clearQueue() = mainHandler.post {
            mediaController?.let { player ->
                player.pause()
                player.clearMediaItems()
            }
            pendingQueue = null
            updatePlayerSnapshot()
        }

        @JavascriptInterface
        fun getState(): String = stateSnapshot
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_PERMISSION_REQUEST)
        }
    }

    @Deprecated("Activity Result APIs can be adopted in a later cleanup")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != FILE_PICKER_REQUEST) return

        val results: Array<Uri>? = when {
            resultCode != RESULT_OK -> null
            data?.clipData != null -> Array(data.clipData!!.itemCount) { i -> data.clipData!!.getItemAt(i).uri }
            data?.data != null -> arrayOf(data.data!!)
            else -> null
        }

        pickedUris = results?.toList() ?: emptyList()
        val persistFlags = (data?.flags ?: 0) and Intent.FLAG_GRANT_READ_URI_PERMISSION
        if (persistFlags != 0) {
            pickedUris.forEach { uri ->
                try {
                    contentResolver.takePersistableUriPermission(uri, persistFlags)
                } catch (_: SecurityException) {
                    // Some document providers grant temporary read access only.
                }
            }
        }

        fileChooserCallback?.onReceiveValue(results)
        fileChooserCallback = null
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) {
            webView.resumeTimers()
            webView.onResume()
        }
        mainHandler.removeCallbacks(stateUpdater)
        mainHandler.post(stateUpdater)
    }

    override fun onPause() {
        mainHandler.removeCallbacks(stateUpdater)
        if (::webView.isInitialized) {
            webView.onPause()
            webView.pauseTimers()
        }
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        fileChooserCallback?.onReceiveValue(null)
        fileChooserCallback = null
        mainHandler.removeCallbacks(stateUpdater)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        mediaController = null
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.removeJavascriptInterface("NativePlayer")
            webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val FILE_PICKER_REQUEST = 2401
        private const val NOTIFICATION_PERMISSION_REQUEST = 2402
    }
}
