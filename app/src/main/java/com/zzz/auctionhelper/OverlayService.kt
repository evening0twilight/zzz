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
import android.widget.Toast
import androidx.core.app.NotificationCompat
import java.text.NumberFormat
import java.util.Locale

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
    private lateinit var tvEv: TextView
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

        val density = resources.configuration.densityDpi
        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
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
            text = "⚡ 拍卖大亨估价 HUD"
            setTextColor(Color.parseColor("#D4FF00"))
            textSize = 13f
        }

        tvStatus = TextView(this).apply {
            text = "进入游戏横屏后点「一键识盘」"
            setTextColor(Color.parseColor("#CCCCCC"))
            textSize = 11f
        }

        tvEv = TextView(this).apply {
            text = "期望 EV: --"
            setTextColor(Color.WHITE)
            textSize = 14f
        }

        tvBid = TextView(this).apply {
            text = "建议最高出价: --"
            setTextColor(Color.parseColor("#4ADE80"))
            textSize = 13f
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 10, 0, 0)
        }

        val btnScan = Button(this).apply {
            text = "一键识盘"
            textSize = 11f
            setOnClickListener { captureAndAnalyze() }
        }

        val btnClose = Button(this).apply {
            text = "关闭"
            textSize = 11f
            setOnClickListener { stopSelf() }
        }

        btnRow.addView(btnScan)
        btnRow.addView(btnClose)

        container.addView(title)
        container.addView(tvStatus)
        container.addView(tvEv)
        container.addView(tvBid)
        container.addView(btnRow)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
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
        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initX + (event.rawX - touchX).toInt()
                    params.y = initY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(container, params)
                    true
                }
                else -> false
            }
        }

        windowManager.addView(container, params)
        overlayView = container
    }

    private fun captureAndAnalyze() {
        // Android 14+ 以系统回调的录制区域为准，单应用录屏尺寸可能不同于整屏。
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val metrics = displayMetrics()
            if (imageReader?.width != metrics.widthPixels || imageReader?.height != metrics.heightPixels) {
                try {
                    setupVirtualDisplay(metrics.widthPixels, metrics.heightPixels)
                    tvStatus.text = "已适配屏幕分辨率，请再点一次识盘"
                } catch (e: Exception) {
                    failProjection("调整录屏尺寸失败", e)
                }
                return
            }
        }

        val image = imageReader?.acquireLatestImage()
        if (image == null) {
            tvStatus.text = "未获取到画面帧，请稍后重试"
            return
        }

        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width

            val bitmap = Bitmap.createBitmap(
                image.width + rowPadding / pixelStride,
                image.height,
                Bitmap.Config.ARGB_8888
            )
            bitmap.copyPixelsFromBuffer(buffer)
            val cropped = Bitmap.createBitmap(bitmap, 0, 0, image.width, image.height)
            if (cropped !== bitmap) bitmap.recycle()

            val result = BoardAnalyzer.analyze(cropped)
            cropped.recycle()

            val nf = NumberFormat.getNumberInstance(Locale.US)
            mainHandler.post {
                tvStatus.text = result.summaryText
                tvEv.text = "期望 EV: ${nf.format(result.estimatedEv)}"
                tvBid.text = "建议最高: ${nf.format(result.safeMaxBid)} (止损 ${nf.format(result.rebateBreakeven)})"
            }
        } finally {
            image.close()
        }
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
            .setContentText("点击悬浮窗即可实时识别盘面并估算期望")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        overlayView?.let { windowManager.removeView(it) }
        overlayView = null
        releaseProjection()
    }
}
