package com.zzz.auctionhelper

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

/** 独立的可聚焦小窗。普通识盘悬浮窗仍然不占用游戏的输入焦点。 */
class HudEditor(context: Context, private val windowManager: WindowManager) {
    private val ui = ContextThemeWrapper(context, R.style.Theme_Auction)
    private val lime = ui.getColor(R.color.auction_lime)
    private val muted = Color.parseColor("#C6CAD2")
    private var editor: View? = null

    fun show(value: Valuation?, cost: Long?, onApply: (Valuation, Long, Long?) -> Unit) {
        if (editor != null) return
        val minimum = input("必填", value?.minVal)
        val maximum = input("默认同下限", value?.maxVal)
        val paid = input("无费用填 0", cost)
        val bid = input("选填")
        val price = input("最多两位小数", decimal = true)
        val occupied = input("1 至 120")
        val range = pair("估值下限", minimum, "估值上限", maximum)
        val average = pair("全箱每格均价", price, "实际总占格", occupied)
        val useAverage = CheckBox(ui).apply {
            text = "按全箱均价换算，替换估值区间"
            textSize = 13f
            setTextColor(Color.WHITE)
            buttonTintList = ColorStateList.valueOf(lime)
            minHeight = dp(40)
        }
        val note = label("照填游戏「本局投入」。场费按所选场次自动扣除，请勿另加。", muted)
        val error = label("", Color.parseColor("#FFAE94")).apply {
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val numberFormat = NumberFormat.getIntegerInstance(Locale.US)
        fun total() = AuctionRules.averageTotal(price.text.toString(), occupied.text.toString())
        fun updatePreview() {
            val byCell = useAverage.isChecked
            range.visibility = if (byCell) View.GONE else View.VISIBLE
            average.visibility = if (byCell) View.VISIBLE else View.GONE
            note.text = if (byCell) {
                val result = total()?.let { "整箱约 ${numberFormat.format(it)} · " }.orEmpty()
                result + "仅用确切总占格，勿填已显色格数。场费按场次自动扣，勿另加。"
            } else {
                "照填游戏「本局投入」。场费按所选场次自动扣除，请勿另加。"
            }
        }
        useAverage.setOnCheckedChangeListener { _, _ ->
            error.visibility = View.GONE
            updatePreview()
        }
        listOf(minimum, maximum, paid, bid, price, occupied).forEach { field ->
            field.doAfterTextChanged {
                error.visibility = View.GONE
                if (useAverage.isChecked) updatePreview()
            }
        }
        updatePreview()

        fun invalid(field: EditText, reason: String) {
            field.requestFocus()
            error.text = reason
            error.visibility = View.VISIBLE
        }
        fun applyValues() {
            val values = if (useAverage.isChecked) {
                if ((occupied.text.toString().toIntOrNull() ?: 0) !in 1..120) {
                    return invalid(occupied, "总占格需为 1 至 120 的整数")
                }
                val result = total()?.takeIf { it in 1L..Int.MAX_VALUE.toLong() }
                    ?: return invalid(price, "请核对每格均价，最多保留两位小数")
                Valuation(result, result)
            } else {
                val low = minimum.amount() ?: return invalid(minimum, "请填写估值下限")
                val high = if (maximum.text.isBlank()) low else {
                    maximum.amount() ?: return invalid(maximum, "请核对估值上限")
                }
                if (high < low || high == 0L) return invalid(maximum, "上限应大于零且不低于下限")
                Valuation(low, high)
            }
            val expenses = paid.amount() ?: return invalid(paid, "请填写屏显投入，无费用填 0")
            val offer = if (bid.text.isBlank()) null else {
                bid.amount()?.takeIf { it > 0 } ?: return invalid(bid, "拟出价需为正整数，也可留空")
            }
            dismiss()
            onApply(values, expenses, offer)
        }

        val body = LinearLayout(ui).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            isFocusableInTouchMode = true
            addView(label("校正读数   /   竞拍硬币", lime).apply {
                textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
            })
            addView(useAverage)
            addView(range)
            addView(average)
            addView(pair("屏显投入", paid, "拟出价", bid))
            addView(note)
            addView(error)
            addView(LinearLayout(ui).apply {
                addView(button("取消", false) { dismiss() }, weight())
                addView(button("应用校正", true) { applyValues() }, weight().apply { marginStart = dp(8) })
            })
        }
        bid.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_DONE
        bid.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) {
                applyValues()
                true
            } else false
        }
        val window = object : ScrollView(ui) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
                if (event.action == KeyEvent.ACTION_UP) dismiss()
                return true
            }

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cap = (resources.displayMetrics.heightPixels * 0.86f).toInt()
                val available = View.MeasureSpec.getSize(heightMeasureSpec)
                val height = if (available > 0) minOf(available, cap) else cap
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST))
            }
        }.apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#FA17191E"))
                setStroke(dp(1), Color.parseColor("#50545A"))
            }
            addView(body)
        }
        val params = WindowManager.LayoutParams(
            minOf(dp(354), ui.resources.displayMetrics.widthPixels - dp(16)),
            WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(8)
            y = dp(8)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        try {
            windowManager.addView(window, params)
            editor = window
        } catch (e: RuntimeException) {
            Toast.makeText(ui, "校正窗口打开失败：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun dismiss() {
        val view = editor ?: return
        editor = null
        ui.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(view.windowToken, 0)
        if (view.isAttachedToWindow) windowManager.removeView(view)
    }

    private fun dp(n: Int) = (n * ui.resources.displayMetrics.density).roundToInt()
    private fun weight() = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
    private fun EditText.amount() = AuctionRules.parseAmount(text.toString().trim())

    private fun label(value: String, color: Int) = TextView(ui).apply {
        text = value
        textSize = 12f
        setTextColor(color)
    }

    private fun input(placeholder: String, initial: Long? = null, decimal: Boolean = false) = EditText(ui).apply {
        id = View.generateViewId()
        setSingleLine()
        inputType = InputType.TYPE_CLASS_NUMBER or (if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0)
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NEXT
        filters = arrayOf(InputFilter.LengthFilter(14))
        setSelectAllOnFocus(true)
        setTextColor(Color.WHITE)
        setHintTextColor(muted)
        textSize = 14f
        minHeight = dp(40)
        hint = placeholder
        initial?.let { setText(it.toString()) }
    }

    private fun pair(a: String, first: EditText, b: String, second: EditText): LinearLayout {
        fun field(name: String, control: EditText) = LinearLayout(ui).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(name, muted).apply { labelFor = control.id })
            addView(control)
        }
        return LinearLayout(ui).apply {
            addView(field(a, first), weight())
            addView(field(b, second), weight().apply { marginStart = dp(8) })
        }
    }

    private fun button(title: String, primary: Boolean, action: () -> Unit) = MaterialButton(ui).apply {
        text = title
        textSize = 14f
        cornerRadius = dp(10)
        setTextColor(if (primary) Color.BLACK else Color.WHITE)
        backgroundTintList = ColorStateList.valueOf(if (primary) lime else Color.parseColor("#34363C"))
        setOnClickListener { action() }
    }
}
