package com.himusic.player

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private lateinit var swipeRefresh: SwipeRefreshLayout

    private val prefs by lazy {
        getSharedPreferences("hi_music_prefs", MODE_PRIVATE)
    }

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingPermissions: PermissionRequest? = null

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = filePathCallback ?: return@registerForActivityResult
            filePathCallback = null
            val uris: Array<Uri>? = when {
                result.resultCode != RESULT_OK -> null
                result.data?.data != null -> arrayOf(result.data!!.data!!)
                result.data?.clipData != null -> {
                    val clip = result.data!!.clipData!!
                    Array(clip.itemCount) { clip.getItemAt(it).uri }
                }
                else -> null
            }
            callback.onReceiveValue(uris)
        }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            val request = pendingPermissions
            pendingPermissions = null
            if (request == null) return@registerForActivityResult
            if (granted.values.all { it }) request.grant(request.resources)
            else request.deny()
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* optional */ }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildLayout()
        configureWebView()

        swipeRefresh.setOnRefreshListener { webView.reload() }
        setupBackNavigation()
        requestNotificationPermission()
        maybePromptBatteryOptimization()

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState.getBundle(KEY_WEBVIEW) ?: Bundle())
        } else {
            webView.loadUrl(resolveStartUrl(intent))
        }
    }

    private fun buildLayout() {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor(BG_COLOR))
            fitsSystemWindows = false
        }

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor(BG_COLOR))
            overScrollMode = WebView.OVER_SCROLL_IF_CONTENT_SCROLLS
        }

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = false
        }

        swipeRefresh = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(ACCENT_COLOR)
            setProgressBackgroundColorSchemeColor(Color.parseColor("#1A1A22"))
            addView(
                webView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }

        root.addView(
            swipeRefresh,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(
            progressBar,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(3))
        )
        setContentView(root)

        // Keep content inside the safe area (status bar / nav bar / keyboard).
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.setPadding(0, bars.top, 0, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)

            // Critical for a music player: allow playback without a fresh tap.
            mediaPlaybackRequiresUserGesture = false

            cacheMode = WebSettings.LOAD_DEFAULT
            allowFileAccess = false
            allowContentAccess = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            builtInZoomControls = false
            textZoom = 100
            setGeolocationEnabled(false)

            // Strip the "; wv" marker so sites serve their standard mobile build
            // instead of a reduced WebView variant.
            userAgentString = userAgentString.replace("; wv", "")
        }

        webView.addJavascriptInterface(WebAppInterface(), "HiMusic")

        webView.webViewClient = object : WebViewClient() {

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean = handleUrl(request.url, request.isForMainFrame)

            @Suppress("DEPRECATION")
            @Deprecated("Required for API < 24")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                handleUrl(Uri.parse(url), true)

            override fun onPageFinished(view: WebView, url: String) {
                progressBar.visibility = View.GONE
                swipeRefresh.isRefreshing = false
                injectMediaBridge()
            }

            override fun doUpdateVisitedHistory(
                view: WebView,
                url: String?,
                isReload: Boolean
            ) {
                // Single-page apps change routes without a full page load; the
                // player element can be re-created, so re-attach the bridge.
                injectMediaBridge()
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                if (!request.isForMainFrame) return
                swipeRefresh.isRefreshing = false
                progressBar.visibility = View.GONE
            }
        }

        webView.webChromeClient = object : WebChromeClient() {

            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progressBar.progress = newProgress
                progressBar.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
            }

            override fun onPermissionRequest(request: PermissionRequest): Boolean {
                val needed = request.resources.orEmpty().mapNotNull { resource ->
                    when (resource) {
                        "android.webkit.resource.AUDIO_CAPTURE" ->
                            android.Manifest.permission.RECORD_AUDIO
                        "android.webkit.resource.VIDEO_CAPTURE" ->
                            android.Manifest.permission.CAMERA
                        else -> null
                    }
                }
                if (needed.isEmpty()) {
                    request.deny()
                    return true
                }
                val missing = needed.filter {
                    checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
                }
                return if (missing.isEmpty()) {
                    request.grant(request.resources)
                    true
                } else {
                    pendingPermissions = request
                    permissionLauncher.launch(missing.toTypedArray())
                    true
                }
            }

            @Suppress("DEPRECATION")
            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>?>?,
                fileChooserParams: FileChooserParams
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback =
                    @Suppress("UNCHECKED_CAST")
                    filePathCallback as? ValueCallback<Array<Uri>>

                val mime = fileChooserParams.mimeTypes?.firstOrNull()
                    ?: fileChooserParams.accept.takeIf { it.isNotBlank() }
                    ?: "*/*"

                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = mime
                    if (fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                }

                return try {
                    fileChooserLauncher.launch(Intent.createChooser(intent, "选择文件"))
                    true
                } catch (e: Exception) {
                    this@MainActivity.filePathCallback = null
                    false
                }
            }

            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean = true
        }

        webView.setDownloadListener { url, _, _, _, _ ->
            val activity = this
            runCatching {
                val fileName = Uri.parse(url).lastPathSegment?.takeIf { it.isNotBlank() }
                    ?: "himusic_${System.currentTimeMillis()}.mp3"
                val request = DownloadManager.Request(Uri.parse(url)).apply {
                    setNotificationVisibility(
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                    )
                    setDestinationInExternalPublicDir(
                        Environment.DIRECTORY_DOWNLOADS,
                        fileName
                    )
                }
                val manager = activity.getSystemService(DownloadManager::class.java)
                manager.enqueue(request)
                Toast.makeText(activity, "开始下载…", Toast.LENGTH_SHORT).show()
            }.onFailure {
                runCatching {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            }
        }
    }

    /** Keeps player navigation in-app; sends unrelated hosts to the browser. */
    private fun handleUrl(uri: Uri, isMainFrame: Boolean): Boolean {
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
                true
            }.getOrDefault(true)
        }

        val host = uri.host ?: return false
        val inApp = host == SITE_HOST ||
            host.endsWith(".pages.dev") ||
            host.endsWith(".workers.dev")

        if (!inApp && isMainFrame) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            return true
        }
        return false
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (webView.canGoBack()) webView.goBack()
                    else finish()
                }
            }
        )
    }

    /** Exposes the page's media element to Android's media notification. */
    private fun injectMediaBridge() {
        webView.evaluateJavascript(BRIDGE_JS, null)
    }

    /** Receives real playback state from the page so the service tracks audio. */
    inner class WebAppInterface {
        @android.webkit.JavascriptInterface
        fun onPlaybackState(isPlaying: Boolean) {
            runOnUiThread {
                if (isPlaying) PlaybackService.start(this@MainActivity)
                else PlaybackService.stop(this@MainActivity)
            }
        }
    }
    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(
                android.Manifest.permission.POST_NOTIFICATIONS
            )
        }
    }

    /**
     * Honor MagicOS / OPPO ColorOS freeze background audio unless the app is
     * exempt from battery optimization. Stock Android dialogs are enough on
     * most devices; on those ROMs the user also needs to enable autostart.
     */
    private fun maybePromptBatteryOptimization() {
        if (prefs.getBoolean(KEY_BATTERY_PROMPTED, false)) return
        if (BatteryOptimizationHelper.isIgnoringBatteryOptimizations(this)) {
            prefs.edit().putBoolean(KEY_BATTERY_PROMPTED, true).apply()
            return
        }

        val isOem = isAggressiveOem()
        val message = if (isOem) {
            "为了在锁屏/切后台时持续播放音乐，请在接下来的设置中：\n\n" +
                "1. 允许应用「忽略电池优化」\n" +
                "2. 在「自启动/后台管理」中允许本应用后台运行\n\n" +
                "否则 ${Build.MANUFACTURER} 系统会在息屏后停止播放。"
        } else {
            "为了在锁屏/切后台时持续播放音乐，请允许本应用忽略电池优化。"
        }

        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("开启后台播放")
            .setMessage(message)
            .setPositiveButton("去设置") { _, _ ->
                prefs.edit().putBoolean(KEY_BATTERY_PROMPTED, true).apply()
                BatteryOptimizationHelper.requestIgnoreBatteryOptimizations(this)
                if (isOem) {
                    webView.postDelayed({
                        runCatching {
                            BatteryOptimizationHelper.openAutostartSettings(this)
                        }
                    }, 1200)
                }
            }
            .setNegativeButton("以后再说", null)
            .show()
    }

    private fun isAggressiveOem(): Boolean {
        val brand = (Build.BRAND + " " + Build.MANUFACTURER).lowercase()
        return listOf("honor", "huawei", "oppo", "oneplus", "realme", "vivo", "xiaomi", "redmi", "meizu")
            .any { brand.contains(it) }
    }

    private fun resolveStartUrl(intent: Intent?): String {
        val incoming = intent?.data?.toString() ?: return START_URL
        return if (incoming.startsWith("https://$SITE_HOST")) incoming else START_URL
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onPause() {
        super.onPause()
        // Intentionally do NOT call webView.onPause() or pauseTimers().
        // On Honor MagicOS / OPPO ColorOS, webView.onPause() suspends the page's
        // timers and can stall the <audio> element, killing background playback.
        // The foreground service + WakeLock keep the process alive instead.
    }

    override fun onResume() {
        super.onResume()
        // Guard: onResume may fire without a matching onPause during some
        // configuration changes; calling resumeTimers() is idempotent and safe.
        runCatching { webView.resumeTimers() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val bundle = Bundle()
        webView.saveState(bundle)
        outState.putBundle(KEY_WEBVIEW, bundle)
    }

    override fun onDestroy() {
        // Detach the JS bridge before destroying the WebView so a late page
        // callback cannot touch a dead Activity.
        runCatching { webView.removeJavascriptInterface("HiMusic") }
        runCatching { webView.stopLoading() }
        runCatching { webView.loadUrl("about:blank") }
        PlaybackService.stop(this)
        runCatching {
            (webView.parent as? android.view.ViewGroup)?.removeView(webView)
        }
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        private const val SITE_HOST = "hi-music-share.pages.dev"
        private const val START_URL = "https://hi-music-share.pages.dev/player"
        private const val KEY_WEBVIEW = "webview_state"
        private const val KEY_BATTERY_PROMPTED = "battery_prompted"
        private const val BG_COLOR = "#0E0E12"
        private val ACCENT_COLOR = 0xFF7C5CFF.toInt()

        private val BRIDGE_JS = """
            (function() {
              if (window.__hiMusicBridge) return;
              window.__hiMusicBridge = true;

              function media() {
                return document.querySelector('audio') || document.querySelector('video');
              }

              // ---------- 1. Playback state -> native foreground service ----------
              var lastState = null;
              function report() {
                var m = media();
                if (!m) return;
                var playing = !m.paused && !m.ended && m.readyState > 2;
                if (playing === lastState) return;
                lastState = playing;
                try { window.HiMusic.onPlaybackState(playing); } catch (e) {}
              }

              function attach() {
                var m = media();
                if (!m || m.__hiMusicHooked) return;
                m.__hiMusicHooked = true;
                ['play', 'playing', 'pause', 'ended', 'waiting', 'stalled']
                  .forEach(function(ev) { m.addEventListener(ev, report); });
                report();
              }

              attach();
              var attachObserver = function() {
                var target = document.documentElement || document.body;
                if (!target || target.__hiMusicAttachObserved) return;
                target.__hiMusicAttachObserved = true;
                new MutationObserver(attach).observe(target, {
                  childList: true, subtree: true
                });
              };
              attachObserver();
              setInterval(function() { attachObserver(); attach(); }, 2000);

              window.__hiMusicControl = function(action) {
                var m = media();
                if (!m) return;
                if (action === 'play') m.play().catch(function() {});
                else if (action === 'pause') m.pause();
              };

              // ---------- 2. Media Session -> lock screen / notification ----------
              if (!('mediaSession' in navigator)) return;

              var session = navigator.mediaSession;

              // Best-effort metadata scrape. The site is third-party, so we guess
              // from common patterns and from the <audio> attributes; if nothing
              // is found we fall back to the document title.
              function pickText(selectors) {
                for (var i = 0; i < selectors.length; i++) {
                  var el = document.querySelector(selectors[i]);
                  if (!el) continue;
                  var t = (el.getAttribute('title') || el.textContent || '').trim();
                  if (t && t.length < 120) return t;
                }
                return '';
              }

              function scrapeMeta() {
                var m = media();
                var title = pickText([
                  '[data-testid*="title" i]',
                  '[class*="song-title" i]', '[class*="track-title" i]',
                  '[class*="song-name" i]', '[class*="track-name" i]',
                  '[class*="music-title" i]', '[class*="playing-title" i]',
                  '[class*="now-playing" i] [class*="title" i]',
                  'h1', 'h2'
                ]);
                var artist = pickText([
                  '[data-testid*="artist" i]',
                  '[class*="artist" i]', '[class*="singer" i]',
                  '[class*="performer" i]', '[class*="author" i]'
                ]);

                if (!title) {
                  // Some players put the name on the <audio> element or <title>.
                  title = (m && (m.getAttribute('title') || m.getAttribute('data-title'))) || '';
                }
                if (!title) {
                  title = (document.title || '').split(/[-|–—]/)[0].trim();
                }
                if (!artist) {
                  var parts = (document.title || '').split(/[-|–—]/);
                  if (parts.length > 1) artist = parts.slice(1).join('-').trim();
                }

                var artwork = [];
                var cover = document.querySelector(
                  '[class*="cover" i] img, [class*="artwork" i] img, ' +
                  '[class*="album" i] img, [class*="poster" i] img, ' +
                  'img[class*="album" i], img[class*="cover" i]'
                );
                if (cover) {
                  var src = cover.currentSrc || cover.src;
                  if (src) artwork = [{ src: src }];
                }

                return {
                  title: title || 'Hi Music',
                  artist: artist || '',
                  album: '',
                  artwork: artwork
                };
              }

              function updateMeta() {
                try {
                  var info = scrapeMeta();
                  var key = info.title + '|' + info.artist +
                            '|' + (info.artwork[0] ? info.artwork[0].src : '');
                  if (key === updateMeta.__lastKey) return;
                  updateMeta.__lastKey = key;
                  session.metadata = new MediaMetadata(info);
                } catch (e) {}
              }

              function setHandler(action, fn) {
                try { session.setActionHandler(action, fn); } catch (e) {}
              }

              setHandler('play', function() {
                var m = media();
                if (m) m.play().catch(function() {});
              });
              setHandler('pause', function() {
                var m = media();
                if (m) m.pause();
              });
              setHandler('seekbackward', function(details) {
                var m = media();
                if (!m) return;
                var d = (details && details.seekOffset) || 10;
                m.currentTime = Math.max(0, m.currentTime - d);
              });
              setHandler('seekforward', function(details) {
                var m = media();
                if (!m) return;
                var d = (details && details.seekOffset) || 10;
                m.currentTime = Math.min(m.duration || 0, m.currentTime + d);
              });
              setHandler('seekto', function(details) {
                var m = media();
                if (!m || !details || typeof details.seekTime !== 'number') return;
                m.currentTime = details.seekTime;
              });

              // Next/prev: delegate to the page's own buttons when we can find
              // them, so we don't have to reimplement playlist logic.
              function clickBySelectors(selectors) {
                for (var i = 0; i < selectors.length; i++) {
                  var el = document.querySelector(selectors[i]);
                  if (el) { el.click(); return true; }
                }
                return false;
              }
              setHandler('nexttrack', function() {
                if (window.__hiMusicNext) { window.__hiMusicNext(); return; }
                clickBySelectors([
                  '[data-testid*="next" i]', '[aria-label*="next" i]',
                  '[aria-label*="下一" i]', '[class*="next" i] button',
                  'button[class*="next" i]'
                ]);
              });
              setHandler('previoustrack', function() {
                if (window.__hiMusicPrev) { window.__hiMusicPrev(); return; }
                clickBySelectors([
                  '[data-testid*="prev" i]', '[aria-label*="prev" i]',
                  '[aria-label*="上一" i]', '[class*="prev" i] button',
                  'button[class*="prev" i]'
                ]);
              });

              // Keep metadata / position in sync.
              function safeObserve() {
                var target = document.documentElement || document.body;
                if (!target || target.__hiMusicMetaObserved) return;
                target.__hiMusicMetaObserved = true;
                new MutationObserver(updateMeta).observe(target, {
                  childList: true, subtree: true, characterData: true
                });
              }

              updateMeta();
              safeObserve();
              setInterval(function() { safeObserve(); updateMeta(); }, 3000);

              function syncPosition() {
                var m = media();
                if (!m || !m.duration || !isFinite(m.duration)) return;
                try {
                  session.setPositionState({
                    duration: m.duration,
                    position: Math.min(m.currentTime, m.duration),
                    playbackRate: m.playbackRate || 1
                  });
                } catch (e) {}
              }
              ['play', 'playing', 'timeupdate', 'loadedmetadata', 'seeked']
                .forEach(function(ev) { document.addEventListener(ev, syncPosition, true); });
            })();
        """.trimIndent()
    }
}
