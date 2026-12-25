package com.zzz.auctionhelper

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import kotlin.math.roundToInt

class ClueEditor(context: Context, private val manager: WindowManager, private val book: ClueBook) {
    private val ui = ContextThemeWrapper(context, R.style.Theme_Auction)
    private val lime = ui.getColor(R.color.auction_lime)
    private var window: ScrollView? = null

    private fun dp(n: Int) = (n * ui.resources.displayMetrics.density).roundToInt()
    private fun label(value: String, highlight: Boolean = false) = TextView(ui).apply {
        text = value
        textSize = if (highlight) 14f else 12f
        setTextColor(if (highlight) lime else Color.WHITE)
        setPadding(0, dp(4), 0, dp(4))
    }
    private fun button(name: String, action: () -> Unit) = MaterialButton(ui).apply {
        text = name
        setTextColor(lime)
        backgroundTintList = ColorStateList.valueOf(Color.parseColor("#303238"))
        textSize = 12f
        cornerRadius = dp(9)
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(2), 0, dp(2), 0)
        setOnClickListener { action() }
    }

    private fun row(vararg children: View) = LinearLayout(ui).apply {
        children.forEach { child ->
            addView(child, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(3) })
        }
    }

    fun show(snapshot: Advice?, roomFee: Long, onChange: (Boolean) -> Unit) {
        if (window != null) return
        val body = LinearLayout(ui).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(12))
            isFocusableInTouchMode = true
        }
        val scroll = object : ScrollView(ui) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
                if (event.action == KeyEvent.ACTION_UP) dismiss()
                return true
            }
            override fun onMeasure(w: Int, h: Int) {
                val max = (resources.displayMetrics.heightPixels * .87).toInt()
                val available = View.MeasureSpec.getSize(h).takeIf { it > 0 } ?: max
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(minOf(available, max), View.MeasureSpec.AT_MOST))
            }
        }.apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(15).toFloat()
                setColor(Color.parseColor("#FB181B20"))
            }
            addView(body)
        }
        fun hideKeyboard() {
            ui.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(scroll.windowToken, 0)
        }
        val content = LinearLayout(ui).apply { orientation = LinearLayout.VERTICAL }
        fun resetView() {
            hideKeyboard()
            content.removeAllViews()
            scroll.scrollTo(0, 0)
        }
        fun records() {
            resetView()
            val summary = book.deductions()
            if (summary.isNotEmpty()) content.addView(label(summary.joinToString("\n"), true))
            content.addView(label("仅自动收录绿色勾选卡。可补记共享或拍得的线索，换局请点「新局」。"))
            var index: Int? = null
            val field = EditText(ui).apply {
                hint = "例如 S级件数6、全箱每格均价80601.96"
                setTextColor(Color.WHITE)
                textSize = 14f
                filters = arrayOf(InputFilter.LengthFilter(120))
                setSingleLine()
                imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_DONE
            }
            content.addView(field)
            val status = label("每次填写一条，例如「全箱总占格102」。")
            content.addView(status)
            content.addView(row(button("保存") {
                if (!book.save(field.text.toString(), index)) field.error = "请填入一条不重复的线索"
                else { onChange(false); records() }
            }, button("取消编辑") { records() }, button("删除所选") {
                val picked = index
                if (picked == null) status.text = "请先点选下面的一条记录"
                else { book.delete(picked); onChange(false); records() }
            }))
            content.addView(label("本局已知 ${book.known.size} 条 · 点选可改", true))
            book.known.forEachIndexed { i, item ->
                content.addView(label("${i+1}. [${item.source}] ${item.text}").apply {
                    minHeight = dp(40)
                    gravity = Gravity.CENTER_VERTICAL
                    setOnClickListener {
                        index = i
                        status.text = "正在修改第 ${i+1} 条"
                        field.setText(item.text)
                        field.requestFocus()
                        field.selectAll()
                        scroll.scrollTo(0, 0)
                    }
                })
            }
        }

        fun earlyBid() {
            resetView()
            val saved = book.early
            val cost = snapshot?.cost
            val fee = EditText(ui).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_DONE
                hint = "提前竞拍费，按游戏核对"
                textSize = 14f
                setText((if (saved.fee > 0) saved.fee else book.earlyPrice)?.toString().orEmpty())
            }
            val summary = label(book.earlySummary(cost).ifEmpty { saved.who.title }, true)
            content.addView(summary)
            content.addView(label("第2回合共享阶段起可付费发起，成功后自动按起拍价参拍。请在游戏内确认，以下仅记录。"))
            content.addView(fee)
            val included = android.widget.CheckBox(ui).apply {
                text = "屏显投入已含我的抢拍费"
                textSize = 13f
                isChecked = saved.included
                setTextColor(Color.WHITE)
            }
            content.addView(included)
            fun readFee() = AuctionRules.parseAmount(fee.text.toString())?.takeIf { it > 0 }
            fun update(who: Initiator) {
                val amount = if (who == Initiator.ME) readFee() else 0L
                if (amount == null) { fee.error = "请填写实际抢拍费"; return }
                book.early = EarlyBid(who, amount, cost, who == Initiator.ME && included.isChecked)
                onChange(false)
                dismiss()
            }
            content.addView(row(button("我发起") { update(Initiator.ME) },
                button("他人发起") { update(Initiator.OTHER) },
                button("未发起") { update(Initiator.NONE) }))
            val preview = label("", true)
            content.addView(button("试算我发起后的上限") {
                val amount = readFee()
                if (amount == null) fee.error = "请核对费用"
                else preview.text = AuctionRules.bidText(snapshot?.value, cost,
                    roomFee + if (included.isChecked) 0L else amount)
            })
            content.addView(preview)
            content.addView(label("记录后，若下一帧投入已增加至少一笔抢拍费，将视为已计入。若有其他消费，请核对勾选状态。"))
        }

        body.addView(row(button("线索簿") { records() }, button("提前竞拍") { earlyBid() },
            button("新局") {
                resetView()
                content.addView(label("清除当前估值、投入、抢拍及所有线索？"))
                content.addView(row(button("确认开新局") { book.clear(); onChange(true); dismiss() },
                    button("取消") { records() }))
            }, button("完成") { dismiss() }))
        body.addView(content)
        records()
        val params = WindowManager.LayoutParams(
            minOf(dp(358), ui.resources.displayMetrics.widthPixels - dp(12)), -2,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(6)
            y = dp(6)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        try {
            manager.addView(scroll, params)
            window = scroll
        } catch (e: RuntimeException) {
            Toast.makeText(ui, "记录窗口打开失败：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun dismiss() {
        val view = window ?: return
        window = null
        ui.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(view.windowToken, 0)
        if (view.isAttachedToWindow) manager.removeView(view)
    }
}
