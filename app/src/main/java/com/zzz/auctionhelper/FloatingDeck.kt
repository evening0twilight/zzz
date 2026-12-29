package com.zzz.auctionhelper

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal class FloatingDeck(
    private val context: Context,
    private val wm: WindowManager,
    private val scan: () -> Unit,
    private val change: () -> Unit,
    private val newMatch: () -> Unit,
    private val stop: () -> Unit
) {
    private enum class Mode { BALL, EDGE, TIP, CARD, SETTINGS, HISTORY }
    private var mode = Mode.BALL
    private val prefs = context.getSharedPreferences("floating", Context.MODE_PRIVATE)
    private val lime = Color.rgb(214, 255, 69)
    private val ink = Color.rgb(17, 19, 23)
    private val sub = Color.rgb(181, 190, 202)
    private val tile = Color.rgb(46, 50, 58)
    private var dockRight = prefs.getBoolean("right", false)
    private var center = prefs.getFloat("center", .36f)
    private var animator: ValueAnimator? = null
    private var active = false
    private var held = false
    private var busy = false
    private var readableUntil = 0L
    private val pointer = RowPointer(context, wm)
    private val expirePointer = Runnable { pointer.clear() }
    private var data: JSONObject? = null
    private var attention = false
    private val compact get() = prefs.getBoolean("compact", true)
    private val folded get() = if (attention || (compact && data != null)) Mode.TIP else Mode.EDGE
    private var status = "等待横屏拍卖画面"
    private val root = object : FrameLayout(context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { held = true; cancelTimer() }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> { held = false; arm() }
            }
            return super.dispatchTouchEvent(event)
        }
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && popup) {
                if (event.action == KeyEvent.ACTION_UP) show(Mode.CARD)
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }
    private val params = WindowManager.LayoutParams(
        WRAP_CONTENT, WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.LEFT }
    private val fold = Runnable { if (active && !held && !popup) show(folded) }
    private val metrics get() = context.resources.displayMetrics
    private val popup get() = mode == Mode.SETTINGS || mode == Mode.HISTORY
    val auto get() = prefs.getBoolean("auto", true)
    val canAutoScan get() = !popup && !held &&
        (mode != Mode.CARD || singleApp || android.os.SystemClock.uptimeMillis() >= readableUntil)
    private val singleApp get() = prefs.getBoolean("single", false)
    fun visibleLeft(w: Int) = if (singleApp || dockRight || popup) 0 else coveredWidth(w)
    fun visibleRight(w: Int) = if (singleApp || !dockRight || popup) w else w - coveredWidth(w)
    private fun coveredWidth(w: Int) = ((params.width + dp(4)).toLong() * w /
        metrics.widthPixels.coerceAtLeast(1)).toInt()

    private val delay get() = prefs.getInt("delay", 4)
    private fun dp(value: Int) = (value * metrics.density).roundToInt()
    private fun weighted() = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
    private fun box(color: Int, radius: Int = 12) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    private fun label(value: String, size: Int, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
    private fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun LinearLayout.action(name: String, primary: Boolean = false, run: () -> Unit): TextView {
        val view = label(name, 13, if (primary) ink else Color.WHITE, true).apply {
            background = box(if (primary) lime else tile, 10)
            gravity = Gravity.CENTER
            minHeight = dp(39)
            setOnClickListener { run() }
        }
        addView(view, weighted().apply { setMargins(dp(2), dp(3), dp(2), dp(2)) })
        return view
    }
    private fun wrap(contents: View, maxHeight: Int): ScrollView = object : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxHeight.coerceAtLeast(dp(52)), MeasureSpec.AT_MOST))
        }
    }.apply { addView(contents, MATCH_PARENT, WRAP_CONTENT) }

    fun configuration() = JSONObject().apply {
        put("strategy", prefs.getString("strategy", "1207"))
        put("tier", prefs.getString("tier", "mid"))
        put("risk_mode", prefs.getString("risk", "conservative"))
        put("agent_mode", prefs.getString("agent", "miyabi"))
        put("final_bid_seconds", prefs.getInt("seconds", 5))
        put("keep_z", prefs.getBoolean("keepZ", false))
        put("keep_s", prefs.getBoolean("keepS", false))
    }.toString()

    private fun cancelTimer() {
        root.removeCallbacks(fold)
        animator?.cancel()
        animator = null
    }
    private fun arm() {
        root.removeCallbacks(fold)
        if (!held && !popup && mode != Mode.EDGE && mode != Mode.TIP && delay > 0)
            root.postDelayed(fold, delay * 1000L)
    }
    fun attach() {
        wm.addView(root, params)
        active = true
        show(Mode.BALL)
    }
    private fun clearPointer() {
        root.removeCallbacks(expirePointer)
        pointer.clear()
    }
    fun close() {
        clearPointer()
        cancelTimer()
        if (active) wm.removeView(root)
        active = false
    }
    fun resize() { clearPointer(); if (active) show(mode) }
    fun hideForCapture(manual: Boolean): Boolean {
        val table = minOf(metrics.widthPixels, metrics.heightPixels * 16 / 9)
        val gutter = (metrics.widthPixels - table) / 2 + table * (if (dockRight) 35 else 122) / 1000
        val hidden = !singleApp && (manual || (mode != Mode.EDGE && params.width > gutter))
        // Keep the touch target attached during full-screen capture.
        if (hidden) {
            params.alpha = 0f
            wm.updateViewLayout(root, params)
        }
        return hidden
    }
    fun restore() {
        if (params.alpha == 0f && active) {
            params.alpha = 1f
            wm.updateViewLayout(root, params)
        }
    }
    fun working(value: Boolean) {
        busy = value
        scanButton?.apply { isEnabled = !value; text = if (value) "识别中" else "识盘" }
    }
    fun waiting() = update(null, "等待新画面 · 暂停建议", true)
    fun update(result: JSONObject?, message: String = "", issue: Boolean = false, ratio: Double = 0.0) {
        root.removeCallbacks(expirePointer)
        val target = result?.optJSONObject("target")
        if (active && !popup && target != null && prefs.getBoolean("mark", true)) {
            pointer.display(target, ratio)
            root.postDelayed(expirePointer, 3500)
        } else pointer.clear()
        data = result
        status = message
        attention = issue
        if (!held && !popup && mode != Mode.CARD && mode != folded &&
            (mode != Mode.BALL || folded == Mode.TIP)) show(folded)
        else render()
    }
    private var headline: TextView? = null
    private var amounts: TextView? = null
    private var detail: TextView? = null
    private var header: TextView? = null
    private var scanButton: TextView? = null
    private var dot: View? = null

    private fun show(next: Mode) {
        cancelTimer()
        val startX = params.x
        val previous = mode
        mode = next
        if (popup) clearPointer()
        if (next == Mode.CARD) readableUntil = android.os.SystemClock.uptimeMillis() + 4100L
        root.removeAllViews()
        headline = null; amounts = null; detail = null; header = null; scanButton = null; dot = null
        params.flags = if (popup) WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        val size = when (mode) {
            Mode.BALL -> 46
            Mode.EDGE -> 24
            Mode.TIP -> 139
            Mode.CARD -> 304
            else -> 382
        }
        params.width = minOf(dp(size), metrics.widthPixels - dp(16))
        if (mode == Mode.TIP && !singleApp && !dockRight) {
            val table = minOf(metrics.widthPixels, metrics.heightPixels * 16 / 9)
            params.width = minOf(params.width, maxOf(dp(114), (metrics.widthPixels-table)/2 + table*122/1000))
        }
        val child = when (mode) {
            Mode.TIP -> tip()
            Mode.BALL, Mode.EDGE -> ball()
            Mode.CARD -> card()
            Mode.SETTINGS -> settings()
            Mode.HISTORY -> history()
        }
        root.addView(child, MATCH_PARENT, WRAP_CONTENT)
        render()
        working(busy)
        root.measure(View.MeasureSpec.makeMeasureSpec(params.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.AT_MOST))
        val maxX = (metrics.widthPixels - params.width).coerceAtLeast(0)
        val maxY = (metrics.heightPixels - root.measuredHeight).coerceAtLeast(0)
        val endX = if (popup) maxX / 2 else if (dockRight) maxX else 0
        params.y = if (popup) maxY / 2 else
            (center * metrics.heightPixels - root.measuredHeight / 2).roundToInt().coerceIn(0, maxY)
        params.x = endX
        wm.updateViewLayout(root, params)
        if (mode == Mode.EDGE && previous != mode && startX != endX) {
            animator = ValueAnimator.ofInt(startX, endX).apply {
                duration = 200
                addUpdateListener {
                    params.x = it.animatedValue as Int
                    if (active) wm.updateViewLayout(root, params)
                }
                start()
            }
        }
        arm()
    }

    @Suppress("ClickableViewAccessibility")
    private fun drag(view: View, onTap: () -> Unit) {
        var x = 0; var y = 0; var downX = 0f; var downY = 0f; var moved = false
        // Replacing the touched child inside dispatchTouchEvent causes a nested
        // ACTION_CANCEL and corrupts the FrameLayout on Android 11.
        view.setOnClickListener { root.post { if (active && view.isAttachedToWindow) onTap() } }
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY; moved = false
                    x = params.x; y = params.y
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) + abs(dy) > dp(5)) moved = true
                    if (moved) {
                        params.x = (x + dx.toInt()).coerceIn(0, (metrics.widthPixels - root.width).coerceAtLeast(0))
                        params.y = (y + dy.toInt()).coerceIn(0, (metrics.heightPixels - root.height).coerceAtLeast(0))
                        wm.updateViewLayout(root, params)
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) v.performClick() else {
                    dockRight = params.x + root.width / 2 >= metrics.widthPixels / 2
                    center = (params.y + root.height / 2f) / metrics.heightPixels
                    prefs.edit().putBoolean("right", dockRight).putFloat("center", center).apply()
                    root.post { if (active && v.isAttachedToWindow) show(mode) }
                }
                MotionEvent.ACTION_CANCEL -> if (moved) root.post { if (active && v.isAttachedToWindow) show(mode) }
            }
            true
        }
    }
    private fun ball() = FrameLayout(context).apply {
        val edge = mode == Mode.EDGE
        val r = dp(24).toFloat()
        val flat = if (edge) 0f else r
        background = box(if (edge) 0xDF1B1E25.toInt() else lime, 24).apply {
            val l = if (dockRight) r else flat
            val t = if (dockRight) flat else r
            cornerRadii = floatArrayOf(l,l,t,t,t,t,l,l)
            setStroke(dp(1), if (edge) 0x6079808B else ink)
        }
        contentDescription = "展开拍卖助手，可拖动"
        if (edge) addView(label(if (dockRight) "‹" else "›", 23, lime, true).apply {
            gravity = Gravity.CENTER
        }, MATCH_PARENT, dp(48))
        else addView(ImageView(context).apply {
            setImageResource(R.drawable.gavel)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }, MATCH_PARENT, dp(46))
        dot = View(context).also {
            addView(it, FrameLayout.LayoutParams(dp(9), dp(9), Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM)
                .apply { bottomMargin = dp(3) })
        }
        drag(this) { show(Mode.CARD) }
    }

    private fun surface() = column().apply {
        background = box(0xFA181B21.toInt(), 18).apply { setStroke(dp(1), 0x554D5668) }
        setPadding(dp(10), dp(8), dp(10), dp(9))
        elevation = dp(5).toFloat()
    }
    private fun tip() = column().apply {
        background = box(0xF0181B21.toInt(), 12).apply { setStroke(dp(1), 0x88768394.toInt()) }
        setPadding(dp(5), dp(5), dp(5), dp(5))
        headline = label("", 13, lime, true).also { it.maxLines = 2; addView(it) }
        amounts = label("", 12, Color.WHITE, true).also { addView(it) }
        detail = label("", 11, sub).also { it.maxLines = 2; addView(it) }
        drag(this) { show(Mode.CARD) }
    }
    private fun card() = surface().apply {
        addView(row().apply {
            header = label("", 12, sub, true).also { title ->
                title.minHeight = dp(36)
                addView(title, weighted())
                drag(title) { show(folded) }
            }
            addView(label("收起", 12, lime, true).apply {
                minHeight = dp(36)
                setOnClickListener { show(folded) }
            })
        })
        val body = column().apply {
            headline = label("", 16, lime, true).also { addView(it) }
            amounts = label("", 14, Color.WHITE, true).also { addView(it) }
            detail = label("", 12, sub).also { addView(it) }
        }
        addView(wrap(body, minOf(dp(175), metrics.heightPixels - dp(148))))
        addView(row().apply {
            scanButton = action("识盘", true) { scan() }
            action("记录") { show(Mode.HISTORY) }
            action("设置") { show(Mode.SETTINGS) }
            action("退出") { stop() }
        })
    }
    private fun render() {
        val result = data
        val color = runCatching { Color.parseColor(result?.optString("color") ?: "#D6FF45") }.getOrDefault(lime)
        dot?.background = box(if (result == null) tile else color, 6).apply { setStroke(dp(1), ink) }
        val refresh = when {
            !auto -> "手动"
            else -> "自动"
        }
        header?.text = listOf(refresh, result?.optString("tier"),
            result?.optString("agent"), result?.optInt("round")?.takeIf { it > 0 }?.let { "R$it" })
            .filterNot { it.isNullOrBlank() }.joinToString(" · ")
        val small = mode == Mode.TIP
        if (result == null) {
            headline?.text = if (small) status.substringBefore('\n').take(26) else status
            headline?.setTextColor(if (attention) 0xFFFFBE69.toInt() else lime)
            amounts?.visibility = View.GONE
            detail?.text = if (small) "轻点查看详情  ›" else
                "请确认共享范围包含游戏，保持横屏并显示完整拍卖界面。点「识盘」重试。"
            return
        }
        val warn = result.optString("warning")
        val rate = when {
            !result.isNull("rate") -> String.format(Locale.US, "回本约 %.1f%%", 100 * result.optDouble("rate"))
            warn.isNotEmpty() -> "回本率待核"
            result.optLong("limit") <= 0 -> "暂无可用上限"
            else -> "回本率暂无"
        }
        val slot = result.optInt("slot")
        fun money(key: String) = String.format(Locale.US, "%,d", result.optLong(key))
        val buy = if (slot > 0) "买第 ${slot} 条" +
            (if (result.isNull("price")) "" else " · ${money("price")}") else ""
        val bidding = result.optString("stage") == "clue_bid"
        val progress = "R${result.optInt("round")} · 投入 ${money("spent")}"
        val head = result.optString("head")
        val caution = 0xFFFFBA6B.toInt()
        headline?.text = when {
            small && bidding -> head.substringBefore("（").replace("选 选项", "选第 ").replace(" -> ", " · ")
            small && buy.isNotBlank() -> buy + result.optString("offer").takeIf { it.isNotEmpty() }
                ?.let { "\n" + it.removePrefix("本场藏品的").take(9) }.orEmpty()
            small && warn.isNotEmpty() && result.optString("stage") == "final_bid" -> "场次待核 · 勿跟价"
            else -> head
        }
        headline?.setTextColor(if (small) lime else color)
        val hasPrice = !result.isNull("total") && !result.isNull("limit")
        val estimate = "估值 ${money("total")}"
        val limit = (if (bidding) "整箱上限 " else "上限 ") + money("limit")
        val ref = if (result.optLong("estHigh") > 0 && !result.isNull("estLow"))
            "参考 ${money("estLow")} – ${money("estHigh")}" else ""
        amounts?.text = when {
            small && warn.isNotEmpty() && ref.isNotEmpty() ->
                String.format(Locale.US, "参考 %.1f–%.1f 万", result.optLong("estLow") / 10000.0,
                    result.optLong("estHigh") / 10000.0)
            small -> "$estimate\n$limit"
            warn.isNotEmpty() -> "试算 · $estimate   $limit"
            else -> "$estimate   $limit"
        }
        amounts?.visibility = if (hasPrice) View.VISIBLE else View.GONE
        amounts?.setTextColor(if (warn.isNotEmpty() && !small) caution else Color.WHITE)
        detail?.setTextColor(if (warn.isNotEmpty()) caution else sub)
        detail?.text = if (small) {
            when {
                warn.isNotEmpty() -> "场次待核 · 勿跟价  ›"
                bidding && hasPrice -> "$progress\n按上限$rate  ›"
                hasPrice -> "按上限$rate  ›"
                else -> result.optString("detail").ifBlank { "轻点查看详情  ›" }
            }
        } else {
            val method = result.optString("method")
            val source = result.optString("source")
            listOf(
                if (warn.isNotEmpty()) "$warn · 按${result.optString("modelTier")}试算" else "",
                if (hasPrice) listOf("按上限成交 · $rate", method, source).filter { it.isNotBlank() }.joinToString(" · ") else "",
                if (bidding) progress else "", ref, result.optString("detail"), result.optJSONArray("hints")?.optString(0).orEmpty()
            ).filter { it.isNotBlank() }.distinct().joinToString("\n")
        }
    }

    private fun popup(title: String, contents: LinearLayout, footer: LinearLayout) = surface().apply {
        addView(row().apply {
            addView(label(title, 17, Color.WHITE, true), weighted())
            addView(label("返回", 13, lime, true).apply {
                minHeight = dp(38)
                setOnClickListener { show(Mode.CARD) }
            })
        })
        addView(wrap(contents, minOf(dp(390), metrics.heightPixels - dp(152))))
        addView(footer)
    }

    private fun settings(): View {
        val draft = prefs.all.toMutableMap<String, Any?>()
        val body = column()
        fun choices(title: String, key: String, options: List<Pair<Any, String>>, columns: Int = 3) {
            body.addView(label(title, 12, sub, true).apply { setPadding(dp(4),dp(9),0,dp(3)) })
            val buttons = mutableMapOf<Any, TextView>()
            fun paint() {
                val selected = draft[key] ?: options.first().first
                for ((value, button) in buttons) {
                    button.background = box(if (value == selected) lime else tile, 10)
                    button.setTextColor(if (value == selected) ink else Color.WHITE)
                }
            }
            for (group in options.chunked(columns)) {
                body.addView(row().apply {
                    group.forEach { (value, name) ->
                        buttons[value] = action(name) { draft[key] = value; paint() }
                    }
                    repeat(columns - group.size) { addView(View(context), weighted()) }
                })
            }
            paint()
        }
        choices("识盘方式", "auto", listOf(true to "自动识盘", false to "点按识盘"), 2)
        choices("推荐线索标记", "mark", listOf(true to "按钮旁标出", false to "关闭标记"), 2)
        choices("对局收起后", "compact", listOf(true to "常显建议", false to "只留边签"), 2)
        choices("自动贴边", "delay", listOf(4 to "4 秒", 8 to "8 秒", 0 to "不收起"))
        choices("共享范围 · 与系统授权保持一致", "single", listOf(false to "整个屏幕", true to "仅游戏"), 2)
        body.addView(label("整屏模式遮挡棋盘时，取帧会短暂隐藏面板。仅共享游戏可避免闪动。回本率按上限成交并扣除场费和投入估算。", 12, sub))
        choices("PC 估值策略", "strategy", listOf("1207" to "1207 · 默认", "exact_calc" to "精确组合"), 2)
        choices("风险偏好", "risk", listOf("conservative" to "稳健", "neutral" to "中性", "aggressive" to "激进"))
        choices("未识别场次时使用", "tier", listOf("mid" to "新贵场", "vip" to "富豪场"), 2)
        choices("未识别代理人时使用 · 下局生效", "agent", listOf(
            "miyabi" to "星见雅", "nangong_yu" to "南宫羽", "wanzhou" to "挽昼",
            "remiel" to "蕾米埃尔", "kafka" to "卡芙卡", "ellen" to "艾莲",
            "ye_shunguang" to "叶瞬光", "nicole" to "妮可", "vivian" to "薇薇安",
            "pelois" to "佩洛伊斯", "severian" to "赛维里安", "fioni" to "菲欧妮"))
        choices("终拍提示窗口", "seconds", (5 downTo 1).map { it to "$it 秒" }, 5)
        for (grade in listOf("Z", "S"))
            choices("物品转换 · $grade 级", "keep$grade", listOf(false to "不保留", true to "保留"), 2)
        return popup("助手设置", body, row().apply {
            action("取消") { show(Mode.CARD) }
            action("保存设置", true) {
                val editor = prefs.edit()
                for ((key, value) in draft) when (value) {
                    is Int -> editor.putInt(key, value)
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                }
                editor.apply()
                change()
                show(Mode.BALL)
            }
        })
    }

    private fun history(): View {
        val body = column()
        val clues = data?.optJSONArray("clues")
        body.addView(label("本局线索  ·  ${clues?.length() ?: 0}", 13, lime, true))
        if (clues == null || clues.length() == 0) body.addView(label("暂无已确认线索", 13, sub))
        else for (i in 0 until clues.length()) body.addView(label("${i+1}   ${clues.optString(i)}", 13))
        body.addView(label("最近结算  ·  实值 / 净收益", 13, lime, true).apply {
            setPadding(dp(4),dp(12),0,dp(4))
        })
        val summaries = context.noBackupFilesDir.resolve("matches/history.jsonl")
        val rows = runCatching { summaries.readLines().takeLast(10).asReversed() }.getOrDefault(emptyList())
        if (rows.isEmpty()) body.addView(label("结算画面稳定后自动保存", 13, sub))
        for (line in rows) {
            val item = runCatching { JSONObject(line) }.getOrNull() ?: continue
            val id = item.optString("match_id").takeLast(6)
            val time = id.chunked(2).joinToString(":")
            val pnl = if (item.isNull("my_pnl")) "—" else "%+,d".format(Locale.US, item.optLong("my_pnl"))
            body.addView(label("$time    ${item.optLong("box_value")}  /  $pnl", 13))
        }
        return popup("对局记录", body, row().apply {
            action("开始新局") { newMatch(); show(Mode.BALL) }
            action("完成", true) { show(Mode.CARD) }
        })
    }
}
