package com.zzz.auctionhelper

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.res.Configuration
import android.content.Context
import android.os.SystemClock
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import java.nio.ByteBuffer

class OverlayService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL_ID = "zzz_auction_overlay"
        private const val NOTIF_ID = 1001
    }

    private lateinit var windowManager: WindowManager
    private var deck: FloatingDeck? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val worker = ScannerRuntime.worker
    private val scanner = lazy { ScannerRuntime.acquire(applicationContext) }
    private val health = CaptureHealth()
    private val page = PageGuard()
    private val monitor = object : Runnable {
        override fun run() {
            if (page.active && verifyPage()) mainHandler.postDelayed(this, 150)
        }
    }
    private var sourceWidth = 0
    private var sourceHeight = 0
    private var rgba = ByteArray(0)
    private var workerBusy = false
    private var scanId = 0
    private var scanning = false
    private var lastFrameAt = 0L
    private val automatic = Runnable { captureAndAnalyze(false) }
    private val mainHandler = Handler(Looper.getMainLooper())

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            if (mediaProjection == null) return
            Toast.makeText(this@OverlayService, "屏幕共享已结束，请回助手重新授权", Toast.LENGTH_LONG).show()
            releaseProjection(stopProjection = false)
            stopSelf()
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (virtualDisplay == null || width <= 0 || height <= 0) return
            try {
                setupVirtualDisplay(width, height)
            } catch (e: Exception) {
                failProjection("调整录屏尺寸失败", e)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (mediaProjection != null) return START_NOT_STICKY

        try {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else {
                startForeground(NOTIF_ID, notification)
            }

            val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
            val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent?.getParcelableExtra(EXTRA_DATA)
            }
            check(resultCode == Activity.RESULT_OK && data != null) { "缺少录屏授权，请重新授权" }

            val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = checkNotNull(mpManager.getMediaProjection(resultCode, data)) { "无法获取录屏会话" }
            mediaProjection?.registerCallback(projectionCallback, mainHandler)
            val metrics = displayMetrics()
            setupVirtualDisplay(metrics.widthPixels, metrics.heightPixels)
            showOverlay()
        } catch (e: Exception) {
            failProjection("启动录屏悬浮窗失败", e)
        }

        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun displayMetrics() = DisplayMetrics().also {
        windowManager.defaultDisplay.getRealMetrics(it)
    }

    private fun setupVirtualDisplay(width: Int, height: Int, replace: Boolean = false) {
        val projection = mediaProjection ?: return
        val previous = imageReader
        val resized = width != sourceWidth || height != sourceHeight
        if (!replace && !resized && previous != null) return
        if (resized && previous != null) {
            cancelScan("正在适配新画面")
            health.reset()
        }
        val density = resources.configuration.densityDpi
        // Avoid allocating several full-resolution display buffers on high-DPI
        // devices. VisionAnalyzer ultimately analyzes a 1280 x 720 table.
        val scale = minOf(1.0, (if (health.failures >= 2) 720.0 else 1080.0) / minOf(width, height))
        val w = (width * scale).toInt().coerceAtLeast(1)
        val h = (height * scale).toInt().coerceAtLeast(1)
        val next = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        try {
            val display = virtualDisplay
            if (display == null) {
                virtualDisplay = checkNotNull(projection.createVirtualDisplay(
                    "ZZZScreenCapture", w, h, density,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, next.surface, null, null
                )) { "无法创建虚拟显示" }
            } else {
                if (previous?.width != w || previous.height != h) display.resize(w, h, density)
                display.surface = next.surface
            }
        } catch (e: Exception) {
            next.close()
            throw e
        }
        imageReader = next
        sourceWidth = width
        sourceHeight = height
        previous?.close()
    }

    private fun recoverCapture(cause: Exception?) {
        val overlay = deck ?: return
        stopMonitoring()
        health.failure()
        scanId++
        scanning = false
        lastFrameAt = 0L
        overlay.restore()
        overlay.working(false)
        val attempt = health.failures
        Log.w("OverlayService", "Replacing reader #$attempt (${sourceWidth}x$sourceHeight)", cause)
        var reason = cause?.javaClass?.simpleName ?: "共享画面未更新"
        try {
            setupVirtualDisplay(sourceWidth, sourceHeight, replace = true)
        } catch (e: Exception) {
            // The old surface remains owned until a replacement is attached.
            reason = e.javaClass.simpleName
            Log.e("OverlayService", "Reader replacement failed", e)
        }
        val message = if (attempt < 3) "正在恢复画面 · $attempt" else
            "画面中断 · 第 ${attempt} 次重连\n$reason\n若未恢复，请退出助手后重新共享游戏"
        overlay.update(null, message, true)
        if (!overlay.auto && attempt > 1) overlay.update(null, "画面未恢复 · 点识盘再试\n$reason", true)
        if (overlay.auto) schedule(health.retryDelayMs)
        else if (attempt == 1) {
            val retryId = scanId
            mainHandler.postDelayed({ if (scanId == retryId && deck === overlay) captureAndAnalyze(true) },
                health.retryDelayMs)
        }
    }

    private fun failProjection(message: String, error: Exception) {
        Log.e("OverlayService", message, error)
        val detail = error.message ?: "无详细信息"
        Toast.makeText(this, "$message：${error.javaClass.simpleName} - $detail", Toast.LENGTH_LONG).show()
        releaseProjection()
        stopSelf()
    }

    private fun releaseProjection(stopProjection: Boolean = true) {
        deck?.close()
        deck = null
        cancelScan("")
        val projection = mediaProjection
        mediaProjection = null
        projection?.unregisterCallback(projectionCallback)
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        if (stopProjection) projection?.stop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        deck?.resize()
    }

    private fun showOverlay() {
        deck = FloatingDeck(this, windowManager,
            scan = { captureAndAnalyze(true) },
            change = { cancelScan("已保存设置，等待识盘") },
            newMatch = {
                cancelScan("已开新局")
                worker.execute { if (scanner.isInitialized()) scanner.value.reset() }
            },
            stop = { stopSelf() })
        deck?.attach()
        val current = deck
        workerBusy = true
        current?.working(true)
        current?.update(null, "正在准备识别引擎…", true)
        // Queue behind the preload. Do not capture a screenshot which would
        // sit in the queue during Python/ONNX initialization.
        worker.execute {
            val failure = try {
                scanner.value
                null
            } catch (e: Throwable) {
                if (e !is Exception && e !is LinkageError) throw e
                Log.e("OverlayService", "Scanner initialization failed", e)
                "引擎初始化失败 · ${e.javaClass.simpleName}"
            }
            mainHandler.post {
                if (deck === current) {
                    workerBusy = false
                    current?.working(false)
                    if (failure != null) {
                        current?.update(null, failure, true)
                        schedule(2000)
                    } else if (current?.auto == true) schedule(80)
                    else current?.update(null, "已就绪 · 点识盘")
                }
            }
        }
    }

    private fun schedule(delay: Long) {
        mainHandler.removeCallbacks(automatic)
        if (deck?.auto == true) mainHandler.postDelayed(automatic, delay.coerceAtLeast(80))
    }

    private fun cancelScan(message: String, issue: Boolean = false) {
        stopMonitoring()
        lastFrameAt = 0L
        scanId++
        scanning = false
        deck?.apply {
            restore()
            working(false)
            update(null, message, issue)
        }
        schedule(900)
    }

    private fun stopMonitoring() {
        mainHandler.removeCallbacks(monitor)
        page.clear()
    }

    // Runs only on the capture thread. Never keep a second Image or write to
    // the worker's RGBA buffer while checking for an intervening page change.
    private fun verifyPage(): Boolean {
        val overlay = deck ?: return false
        val reader = imageReader ?: return false
        val now = SystemClock.uptimeMillis()
        val same = try {
            health.read(reader::acquireLatestImage) { image ->
                val plane = image.planes.first()
                check(plane.pixelStride == 4)
                page.matches(plane.buffer, image.width, image.height, plane.rowStride, now,
                    overlay.visibleLeft(image.width), overlay.visibleRight(image.width))
            }
        } catch (e: Exception) {
            recoverCapture(e)
            return false
        }
        if (same == false || (same == null && page.expired(now))) {
            cancelScan(if (same == false) "画面变化 · 正在刷新" else "等待新画面 · 暂停建议", true)
            schedule(80)
            return false
        }
        return true
    }

    private fun captureAndAnalyze(manual: Boolean) {
        val overlay = deck ?: return
        if (scanning) return
        if (workerBusy) {
            schedule(160)
            return
        }
        if (!manual && !overlay.canAutoScan) {
            schedule(400)
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val metrics = displayMetrics()
            try {
                setupVirtualDisplay(metrics.widthPixels, metrics.heightPixels)
            } catch (e: Exception) {
                failProjection("调整录屏尺寸失败", e)
                return
            }
        }
        val reader = imageReader ?: return
        if (reader.width <= reader.height) {
            overlay.update(null, "等待横屏拍卖画面")
            schedule(1200)
            return
        }
        mainHandler.removeCallbacks(automatic)
        // Keep the old reference until we can compare the next full frame.
        // A transition may fall between the last probe and this acquisition.
        mainHandler.removeCallbacks(monitor)
        val id = ++scanId
        val start = SystemClock.uptimeMillis()
        scanning = true
        if (lastFrameAt == 0L && !manual && health.failures == 0) overlay.update(null, "正在识别拍卖画面…", true)
        overlay.working(true)
        val config = overlay.configuration()
        val hidden = overlay.hideForCapture(manual)
        if (hidden) {
            // Release every old frame before asking for a fresh one. No Image
            // crosses a callback, resize, retry or worker-thread boundary.
            try {
                reader.acquireLatestImage()?.close()
            } catch (e: Exception) {
                recoverCapture(e)
                return
            }
        }
        mainHandler.postDelayed({
            if (id != scanId || reader !== imageReader || deck !== overlay) return@postDelayed
            val frame = try {
                health.read(reader::acquireLatestImage, ::copyFrame)
            } catch (e: Exception) {
                recoverCapture(e)
                return@postDelayed
            } finally {
                overlay.restore()
            }
            if (frame == null || (hidden && containsPanel(frame.bytes, frame.width, frame.height, frame.stride))) {
                scanning = false
                overlay.working(false)
                if (manual || health.stalled(SystemClock.uptimeMillis())) {
                    recoverCapture(null)
                } else {
                    if (SystemClock.uptimeMillis() - lastFrameAt > 1400) overlay.waiting()
                    schedule(200)
                }
                return@postDelayed
            }
            health.reset()
            if (overlay.auto) {
                if (page.active && !page.matches(ByteBuffer.wrap(frame.bytes), frame.width,
                        frame.height, frame.stride, SystemClock.uptimeMillis(),
                        overlay.visibleLeft(frame.width), overlay.visibleRight(frame.width))) {
                    overlay.update(null, "画面变化 · 正在刷新", true)
                }
                page.start(frame.bytes, frame.width, frame.height, frame.stride, SystemClock.uptimeMillis())
                mainHandler.postDelayed(monitor, 150)
            }
            workerBusy = true
            worker.execute {
                var error = ""
                val result = try {
                    scanner.value.scan(frame.bytes, frame.width, frame.height, frame.stride, config)
                } catch (e: Throwable) {
                    if (e !is Exception && e !is LinkageError) throw e
                    error = "识盘失败 · ${e.javaClass.simpleName}\n${e.message.orEmpty().take(200)}"
                    Log.e("OverlayService", "识盘失败", e)
                    null
                }
                mainHandler.post {
                    workerBusy = false
                    if (id != scanId || deck !== overlay) return@post
                    if (page.active && !verifyPage()) return@post
                    scanning = false
                    overlay.working(false)
                    lastFrameAt = SystemClock.uptimeMillis()
                    if (result == null || result.optString("stage") in listOf("idle", "other", "")) stopMonitoring()
                    when (result?.optString("stage")) {
                        null -> overlay.update(null, error, true)
                        "idle", "other", "" -> overlay.update(null, "未识别拍卖 · ${frame.width}×${frame.height}", true)
                        else -> overlay.update(result, ratio = frame.width.toDouble() / frame.height)
                    }
                    schedule((result?.optLong("period", 1800) ?: 2500) - (lastFrameAt - start))
                }
            }
        }, if (hidden) 120L else 32L)
    }

    private data class Frame(val bytes: ByteArray, val width: Int, val height: Int, val stride: Int)

    private fun copyFrame(image: Image): Frame {
        val plane = image.planes.first()
        val stride = plane.rowStride
        val size = stride * image.height
        val input = plane.buffer
        check(plane.pixelStride == 4 && stride >= image.width * 4)
        check(input.remaining() >= size - stride + image.width * 4)
        // Only one scan may own the buffer, even when a resize cancels its UI.
        if (rgba.size != size) rgba = ByteArray(size)
        input.get(rgba, 0, minOf(input.remaining(), size))
        return Frame(rgba, image.width, image.height, stride)
    }

    private fun containsPanel(pixels: ByteArray, width: Int, height: Int, stride: Int): Boolean {
        // The opaque lime scan button and near-black card surface are both
        // present in a stale full-screen capture. Pixel format is RGBA_8888.
        var button = 0
        var surface = 0
        for (y in 0 until height step 5) for (x in 0 until width step 5) {
            val offset = y * stride + 4 * x
            val r = pixels[offset].toInt() and 255
            val g = pixels[offset + 1].toInt() and 255
            val b = pixels[offset + 2].toInt() and 255
            if (r in 213..215 && g >= 254 && b in 68..70) button++
            if (r in 23..28 && g in 26..31 && b in 32..37) surface++
            if (button >= 36 && surface >= 160) return true
        }
        return false
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "拍卖大亨悬浮窗服务",
            NotificationManager.IMPORTANCE_LOW
        )
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("绝区零拍卖助手运行中")
            .setContentText("点侧边悬浮球查看估值、出价建议和设置")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        releaseProjection()
        mainHandler.removeCallbacksAndMessages(null)
        worker.execute { if (scanner.isInitialized()) ScannerRuntime.release(scanner.value) }
    }
}
