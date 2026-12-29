package com.zzz.auctionhelper

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {
    private val accent by lazy { getColor(R.color.auction_lime) }
    private val ink by lazy { getColor(R.color.auction_black) }
    private val body = Color.parseColor("#EDF0F4")
    private val muted = Color.parseColor("#B5BBC6")
    private val warning = Color.parseColor("#FFB38C")
    private lateinit var permission: TextView
    private lateinit var start: MaterialButton

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        when {
            result.resultCode != Activity.RESULT_OK || data == null -> message("已取消共享，未启动识盘")
            !Settings.canDrawOverlays(this) -> message("悬浮窗权限已关闭，请重新授权")
            else -> try {
                startForegroundService(Intent(this, OverlayService::class.java).apply {
                    putExtra(OverlayService.EXTRA_RESULT_CODE, result.resultCode)
                    putExtra(OverlayService.EXTRA_DATA, data)
                })
                moveTaskToBack(true)
            } catch (e: Exception) {
                message("无法启动悬浮窗：${e.message ?: e.javaClass.simpleName}")
            }
        }
        refreshPermission()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val wide = resources.configuration.screenWidthDp >= 680
        val page = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            isFocusableInTouchMode = true
            setPadding(dp(16), dp(20), dp(16), dp(28))
        }
        val width = minOf(dp(if (wide) 960 else 480), resources.displayMetrics.widthPixels - dp(32))
        val header = row().apply {
            addView(ImageView(context).apply {
                setImageResource(R.drawable.gavel)
                background = panel(accent, 12)
                setPadding(dp(6), dp(6), dp(6), dp(6))
            }, dp(46), dp(46))
            addView(column().apply {
                setPadding(dp(12), 0, 0, 0)
                addView(label("拍卖大亨助手", 22, body, true))
                addView(label("绝区零   /   迷宫诡域", 12, muted))
            }, weighted())
            addView(label("v3.4", 13, accent, true))
        }
        page.addView(header, width, WRAP_CONTENT)
        val sections = column().apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setPadding(0, dp(20), 0, 0)
            val size = if (wide) 0 else MATCH_PARENT
            val weight = if (wide) 1f else 0f
            addView(launchCard(), LinearLayout.LayoutParams(size, WRAP_CONTENT, weight))
            addView(calculator(), LinearLayout.LayoutParams(size, WRAP_CONTENT, weight).apply {
                if (wide) marginStart = dp(14) else topMargin = dp(14)
            })
        }
        page.addView(sections, width, WRAP_CONTENT)
        page.addView(label("画面仅在本机识别，不上传截图，不自动出价。", 12, muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, 0)
        })
        setContentView(ScrollView(this).apply {
            isFillViewport = true
            addView(page, MATCH_PARENT, WRAP_CONTENT)
        })
    }

    private fun launchCard() = card().apply {
        permission = label("", 13, accent, true)
        addView(label("游戏内识盘", 18, body, true))
        addView(permission, spaced(6))
        addView(label(
            "先横屏打开游戏，再回来启动。系统询问共享范围时，优先选《绝区零》，也可选整个屏幕。",
            14, muted
        ), spaced(14))
        start = action("", accent, ink) { begin() }
        addView(start, spaced(14))
        val loading = label("正在预加载识别模型，可先选择游戏…", 12, muted)
        addView(loading, spaced(6))
        ScannerRuntime.prepare(applicationContext, loading)
        addView(label(
            "线索推荐会在对应按钮旁标出。点侧边建议看详情，拖动换边。仅共享游戏时请在设置中选择「仅游戏」。",
            13, muted
        ), spaced(9))
        val check = label("", 12, muted)
        lateinit var test: MaterialButton
        test = action("离线自检", Color.parseColor("#303238"), body) {
            test.isEnabled = false
            check.text = "正在检查文字识别、图鉴与估值引擎…"
            Thread {
                val report = runCatching {
                    AuctionScanner(applicationContext).use { it.selfTest() }
                }.getOrElse { "自检失败 · " + (it.message ?: it.javaClass.simpleName).take(180) }
                runOnUiThread {
                    if (!isDestroyed) {
                        check.text = report
                        test.isEnabled = true
                    }
                }
            }.start()
        }
        addView(test, spaced(12))
        addView(check, spaced(4))
        addView(action("查看竞拍攻略", Color.parseColor("#303238"), body) { showGuide() }, spaced(12))
    }

    override fun onResume() {
        super.onResume()
        refreshPermission()
    }

    private fun refreshPermission() {
        val ready = Settings.canDrawOverlays(this)
        permission.setTextColor(if (ready) accent else warning)
        permission.text = if (ready) "●  悬浮窗已授权  ·  共享需系统确认" else "○  需要允许在其他应用上层显示"
        start.text = if (ready) "选择游戏画面，启动识盘" else "开启悬浮窗权限"
        start.isEnabled = true
    }

    private fun begin() {
        try {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                startActivity(intent)
                return
            }
            start.isEnabled = false
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(manager.createScreenCaptureIntent())
        } catch (e: Exception) {
            refreshPermission()
            message(if (Settings.canDrawOverlays(this)) "无法选择画面：${e.message}"
                    else "请在系统设置中为拍卖大亨助手开启悬浮窗权限")
        }
    }

    private fun calculator() = card().apply {
        addView(label("结算页复盘", 18, body, true))
        addView(label("按结算页输入硬币数，查看对应的净收益。", 13, muted), spaced(4))
        val actual = amountField("盲盒价值", R.id.actual_value)
        val price = amountField("获拍者花费", R.id.final_bid)
        val cost = amountField("自己总费用", R.id.paid_expenses)
        addView(label(
            "获拍者花费已含费用，拍中不用再扣。未拍中时，自己总费用填场费、线索和提前竞拍费之和。",
            12, muted
        ), spaced(10))

        val won = label("—", 17, body, true)
        val missed = label("—", 17, body, true)
        fun resultRow(name: String, value: TextView) = row().apply {
            addView(label(name, 14, body), weighted())
            addView(value)
        }
        addView(resultRow("拍中净收益", won), spaced(14))
        addView(resultRow("未拍中预计净收益", missed), spaced(6))
        addView(label("未拍中时，按获拍者花费超出盲盒价值部分的 25% 估算分成，再扣自己总费用。", 12, muted), spaced(10))

        val format = NumberFormat.getIntegerInstance(Locale.US)
        fun show(view: TextView, amount: Long?) {
            view.text = when {
                amount == null -> "—"
                amount > 0 -> "+${format.format(amount)}"
                else -> format.format(amount)
            }
            view.setTextColor(when {
                amount == null || amount == 0L -> body
                amount > 0 -> accent
                else -> warning
            })
        }
        fun update() {
            val v = actual.text.toString().toLongOrNull()
            val p = price.text.toString().toLongOrNull()
            val c = cost.text.toString().toLongOrNull()
            if (v == null || p == null || p == 0L) {
                show(won, null)
                show(missed, null)
                return
            }
            show(won, v - p)
            show(missed, c?.let { (p - v).coerceAtLeast(0L) / 4 - it })
        }
        val fields = listOf(actual, price, cost)
        fields.forEach { it.doAfterTextChanged { update() } }
        addView(action("清空本局", Color.parseColor("#303238"), body) {
            fields.forEach { it.text.clear() }
        }, spaced(12))
    }

    private fun LinearLayout.amountField(name: String, viewId: Int): EditText {
        val field = EditText(context).apply {
            id = viewId
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(12))
            imeOptions = if (viewId == R.id.paid_expenses) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT
            hint = if (viewId == R.id.paid_expenses) "无费用填 0" else "输入整数"
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            minHeight = dp(48)
            textSize = 15f
            setTextColor(body)
            setHintTextColor(muted)
            setSingleLine()
        }
        addView(row().apply {
            addView(label(name, 14, body).apply { labelFor = viewId }, dp(90), WRAP_CONTENT)
            addView(field, weighted())
        })
        return field
    }

    private fun showGuide() {
        MaterialAlertDialogBuilder(this)
            .setTitle("大赢靠抢，小赢靠躺")
            .setMessage(
                "选线索\n先看能否补足已知信息。全箱平均格价需要乘实际占格数，不能直接乘 120。单类均价只对应该类件数。金色也可能比红色值钱，小块工业紫值得核实。\n\n" +
                "提前竞拍\n第 2 回合共享线索阶段起可付费发起。先看抢拍费，再判断信息优势。抢拍会自动按起拍价参与，仍可能被别人买走。\n\n" +
                "最终出价\n只看当前价容易跟过头。每人最多出价 5 次，先核对下一口和余额。在设置里选择 PC 估值策略和风险偏好，核对场次、投入、线索及价格后再操作。\n\n" +
                "结束共享\n在悬浮窗点「退出」，或通过系统停止共享。"
            )
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    private fun weighted() = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
    private fun spaced(top: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        topMargin = dp(top)
    }

    private fun panel(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun card() = column().apply {
        background = panel(Color.parseColor("#1D1F24"), 18)
        setPadding(dp(18), dp(18), dp(18), dp(18))
    }

    private fun label(value: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        setLineSpacing(dp(2).toFloat(), 1f)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun action(value: String, fill: Int, color: Int, run: () -> Unit) = MaterialButton(this).apply {
        text = value
        textSize = 15f
        setTextColor(color)
        backgroundTintList = ColorStateList.valueOf(fill)
        cornerRadius = dp(12)
        minHeight = dp(54)
        setOnClickListener { run() }
    }

    private fun message(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
