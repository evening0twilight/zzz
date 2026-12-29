package com.zzz.auctionhelper

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.TextView
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

/** Transfer the preloaded scanner to the service on the same serial executor.
 * A parked scanner has never processed a frame. A used one is always closed. */
internal object ScannerRuntime {
    val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var parked: AuctionScanner? = null
    private var inUse = false
    private val expire = Runnable { worker.execute {
        val idle = parked
        parked = null
        idle?.close()
    } }

    private fun preload(app: Context): AuctionScanner {
        val scanner = AuctionScanner(app)
        try {
            scanner.warmUp()
            return scanner
        } catch (e: Throwable) {
            scanner.close()
            throw e
        }
    }

    fun prepare(app: Context, label: TextView) {
        val target = WeakReference(label)
        worker.execute {
            val message = try {
                if (inUse) "识盘服务正在运行" else {
                    if (parked == null) parked = preload(app)
                    main.removeCallbacks(expire)
                    main.postDelayed(expire, 300_000)
                    "识别引擎已就绪"
                }
            } catch (e: Throwable) {
                if (e !is Exception && e !is LinkageError) throw e
                Log.w("ScannerRuntime", "Preload failed", e)
                "预加载失败，启动时将重试"
            }
            main.post { target.get()?.text = message }
        }
    }

    fun acquire(app: Context): AuctionScanner {
        main.removeCallbacks(expire)
        val scanner = parked ?: preload(app)
        parked = null
        inUse = true
        return scanner
    }

    fun release(scanner: AuctionScanner) {
        inUse = false
        scanner.close()
    }
}
