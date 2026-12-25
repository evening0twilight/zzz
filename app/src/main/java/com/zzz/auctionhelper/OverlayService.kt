package com.zzz.auctionhelper

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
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
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ScrollView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import java.util.concurrent.Executors

class OverlayService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL_ID = "zzz_auction_overlay"
        private const val NOTIF_ID = 1001
    }

    private lateinit var windowManager: WindowManager
    private var overlayView: View? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private lateinit var tvStatus: TextView
    private lateinit var tvAmounts: TextView
    private lateinit var tvClues: TextView
    private lateinit var scanButton: Button
    private lateinit var editor: HudEditor
    private val book = ClueBook()
    private lateinit var records: ClueEditor
    private lateinit var logButton: Button
    private var lastResult: Advice? = null
    private val rooms = listOf("大众 · 0" to 0L, "新贵 · 5万" to 50000L, "富豪 · 10万" to 100000L)
    private var room = 0
    private var proposed = false
    private val worker = Executors.newSingleThreadExecutor()
    private val scanner = lazy { AuctionScanner() }
    private var pendingImage: Image? = null
    private var scanId = 0
    private lateinit var tvBid: TextView
    private val mainHandler = Handler(Looper.getMainLooper())

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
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
        editor = HudEditor(this, windowManager)
        records = ClueEditor(this, windowManager, book)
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

    private fun setupVirtualDisplay(width: Int, height: Int) {
        val projection = mediaProjection ?: return
        val previousReader = imageReader
        if (previousReader != null && previousReader.width == width && previousReader.height == height) return

        if (previousReader != null) cancelScan("画面尺寸已变化，请重新识盘")
        val density = resources.configuration.densityDpi
        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        try {
            // 同一次录屏授权只能创建一个 VirtualDisplay，旋转时替换输出表面。
            if (virtualDisplay == null) {
                virtualDisplay = checkNotNull(projection.createVirtualDisplay(
                    "ZZZScreenCapture",
                    width,
                    height,
                    density,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader?.surface,
                    null,
                    null
                )) { "无法创建虚拟显示" }
            } else {
                virtualDisplay?.resize(width, height, density)
                virtualDisplay?.surface = imageReader?.surface
            }
        } finally {
            previousReader?.close()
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
        editor.dismiss()
        records.dismiss()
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

    private fun showOverlay() {
        if (overlayView != null) return

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#DD141619"))
            setPadding(24, 18, 24, 18)
        }

        val title = TextView(this).apply {
            text = "拍卖大亨 v2.0  ·  大赢靠抢，小赢靠躺"
            setTextColor(Color.parseColor("#D4FF00"))
            textSize = 13f
        }

        tvStatus = TextView(this).apply {
            text = "等待翻牌或点击识盘"
            setTextColor(Color.parseColor("#CCCCCC"))
            textSize = 11f
        }

        tvAmounts = TextView(this).apply {
            text = ""
            setTextColor(Color.WHITE)
            textSize = 14f
        }

        tvBid = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#4ADE80"))
            textSize = 13f
        }

        tvClues = TextView(this).apply {
            setTextColor(Color.parseColor("#FFE7AF"))
            textSize = 11f
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 10, 0, 0)
        }

        scanButton = Button(this).apply {
            text = "一键识盘"
            textSize = 11f
            setOnClickListener { captureAndAnalyze() }
        }

        val btnClose = Button(this).apply {
            text = "关闭"
            textSize = 11f
            setOnClickListener { stopSelf() }
        }

        val edit = Button(this).apply {
            text = "校正"
            setOnClickListener {
                if (!scanButton.isEnabled) return@setOnClickListener
                records.dismiss()
                editor.show(lastResult?.value, lastResult?.cost) { v, c, price ->
                    val previous = lastResult
                    val manual = AuctionRules.advise(BoardResult(emptyMap()), v, c, emptyList())
                    display(manual.copy(
                        status = "已手动校正 · 下次识盘更新",
                        clues = previous?.clues.orEmpty(), price = price
                    ), true)
                }
            }
        }
        logButton = Button(this).apply {
            text = "记录 0"
            setOnClickListener {
                if (!scanButton.isEnabled) return@setOnClickListener
                editor.dismiss()
                records.show(lastResult, rooms[room].second) { newGame ->
                    if (newGame) {
                        logButton.text = "记录 0"
                        clearResult("已开新局，核对场次后识盘")
                    } else {
                        logButton.text = "记录 ${book.known.size}"
                        lastResult?.let { display(it, proposed) }
                    }
                }
            }
        }
        val roomButton = Button(this).apply {
            text = rooms[room].first
            setOnClickListener {
                records.dismiss()
                room = (room + 1) % rooms.size
                text = rooms[room].first
                lastResult?.let { display(it, proposed) }
            }
        }
        listOf(scanButton, logButton, roomButton, edit, btnClose).forEachIndexed { i, button ->
            button.minimumWidth = 0
            button.minWidth = 0
            button.setPadding(1, 0, 1, 0)
            button.textSize = 11f
            btnRow.addView(button, LinearLayout.LayoutParams(0, -2, listOf(1.25f, 1.1f, 1.55f, .75f, .75f)[i]))
        }

        val density = resources.displayMetrics.density
        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(tvBid)
            addView(tvAmounts)
            addView(tvStatus)
            addView(tvClues)
        }
        val scroll = object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val limit = (resources.displayMetrics.heightPixels * 0.48f).toInt()
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST))
            }
        }.apply { addView(details) }
        container.addView(title)
        container.addView(scroll)
        container.addView(btnRow)

        val params = WindowManager.LayoutParams(
            minOf((310 * density).toInt(), resources.displayMetrics.widthPixels),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 120
        }

        // 支持拖动悬浮窗
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        title.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    moved = false
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (kotlin.math.abs(event.rawX - touchX) + kotlin.math.abs(event.rawY - touchY) > 6 * density) moved = true
                    params.x = initX + (event.rawX - touchX).toInt()
                    params.y = initY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(container, params)
                    true
                }
                MotionEvent.ACTION_UP -> { if (!moved) title.performClick()
                    true
                }
                else -> false
            }
        }

        title.setOnClickListener {
            val compact = scroll.visibility == View.VISIBLE
            scroll.visibility = if (compact) View.GONE else View.VISIBLE
            btnRow.visibility = scroll.visibility
            title.text = if (compact) "＋ 拍卖助手" else "拍卖大亨 v2.0  ·  大赢靠抢，小赢靠躺"
            params.width = if (compact) (110 * density).toInt() else minOf((310 * density).toInt(), resources.displayMetrics.widthPixels)
            windowManager.updateViewLayout(container, params)
        }
        windowManager.addView(container, params)
        overlayView = container
    }

    private fun display(result: Advice, manual: Boolean = false) {
        lastResult = result
        proposed = manual
        logButton.text = "记录 ${book.known.size}"
        val currentRound = if (book.finalAuction) "最终拍卖" else book.round?.let { "第${it}回合" }.orEmpty()
        tvStatus.text = listOf(currentRound, result.status).filter { it.isNotBlank() }.joinToString(" · ")
        tvAmounts.text = result.amounts
        tvBid.text = if (result.bid.isBlank()) "" else
            AuctionRules.bidText(result.value, result.cost, rooms[room].second + book.early.extra(result.cost), result.price, manual, result.step, result.leading)
        tvClues.text = listOf(book.earlySummary(result.cost), book.notice,
            book.deductions().joinToString("\n"), result.clues, "共享与拍得线索点记录补录 · 换局请清空")
            .filter { it.isNotBlank() }.joinToString("\n")
        (tvBid.parent.parent as? ScrollView)?.scrollTo(0, 0)
    }

    private fun clearResult(message: String) {
        lastResult = null
        tvStatus.text = message
        tvAmounts.text = ""
        tvBid.text = ""
        tvClues.text = ""
    }

    private fun cancelScan(message: String) {
        scanId++
        imageReader?.setOnImageAvailableListener(null, null)
        pendingImage?.close()
        pendingImage = null
        overlayView?.let {
            it.visibility = View.VISIBLE
            scanButton.isEnabled = true
            clearResult(message)
        }
    }

    private fun captureAndAnalyze() {
        val overlay = overlayView ?: return
        if (!scanButton.isEnabled) return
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
        editor.dismiss()
        records.dismiss()
        val id = ++scanId
        scanButton.isEnabled = false
        overlay.visibility = View.INVISIBLE
        clearResult("正在识盘…")
        try {
            // 丢弃隐藏前积压的帧。等待期间只保留最新一帧，避免队列阻塞。
            reader.acquireLatestImage()?.close()
            reader.setOnImageAvailableListener({ source ->
                if (id != scanId || source !== imageReader) return@setOnImageAvailableListener
                try {
                    val latest = source.acquireLatestImage() ?: return@setOnImageAvailableListener
                    pendingImage?.close()
                    pendingImage = latest
                } catch (e: Exception) {
                    cancelScan("获取画面失败：${e.message}")
                }
            }, mainHandler)
            mainHandler.postDelayed({
                if (id != scanId) return@postDelayed
                val frame = try {
                    reader.setOnImageAvailableListener(null, null)
                    reader.acquireLatestImage()?.use { copyFrame(it) } ?: pendingImage?.let { copyFrame(it) }
                } catch (e: Exception) {
                    Log.e("OverlayService", "截图失败", e)
                    null
                } finally {
                    pendingImage?.close()
                    pendingImage = null
                    overlay.visibility = View.VISIBLE
                }
                if (frame == null) {
                    cancelScan("未获取到画面帧，请稍后重试")
                    return@postDelayed
                }
                worker.execute {
                    val result = try {
                        scanner.value.scan(frame)
                    } catch (e: Exception) {
                        Log.e("OverlayService", "识盘失败", e)
                        null
                    } finally {
                        frame.recycle()
                    }
                    mainHandler.post {
                        if (id != scanId || overlayView !== overlay) return@post
                        scanButton.isEnabled = true
                        if (result == null) {
                            clearResult("识盘失败，请重试")
                        } else {
                            book.ingest(result)
                            display(result.advice)
                        }
                    }
                }
            }, 120L)
        } catch (e: Exception) {
            cancelScan("截图失败：${e.message}")
        }
    }

    private fun copyFrame(image: Image): Bitmap {
        val plane = image.planes[0]
        val paddedWidth = plane.rowStride / plane.pixelStride
        val bitmap = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(plane.buffer)
        if (paddedWidth == image.width) return bitmap
        return Bitmap.createBitmap(bitmap, 0, 0, image.width, image.height).also { bitmap.recycle() }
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
            .setContentText("点击一键识盘，读取估值、投入与线索")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        overlayView?.let { windowManager.removeView(it) }
        overlayView = null
        releaseProjection()
        mainHandler.removeCallbacksAndMessages(null)
        worker.execute { if (scanner.isInitialized()) scanner.value.close() }
        worker.shutdown()
    }
}
