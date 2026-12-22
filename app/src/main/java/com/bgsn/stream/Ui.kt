package com.bgsn.stream

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.TextView

const val GOLD = 0xFFFFD960.toInt()
const val NEON = 0xFF00E5FF.toInt()
const val RED = 0xFFE01B24.toInt()
const val GREEN = 0xFF14A44D.toInt()
const val DARK = 0xFF15151F.toInt()

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

fun Context.box(fill: Int, stroke: Int, radius: Int = 10) = GradientDrawable().apply {
    setColor(fill)
    setStroke(dp(2), stroke)
    cornerRadius = dp(radius).toFloat()
}

/** Large, high-contrast button */
fun Context.bigButton(text: String, sizeSp: Float = 18f, onClick: () -> Unit) = Button(this).apply {
    this.text = text
    isAllCaps = true
    setTextColor(Color.WHITE)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    typeface = Typeface.DEFAULT_BOLD
    background = box(DARK, NEON)
    minHeight = dp(52)
    setPadding(dp(10), dp(6), dp(10), dp(6))
    stateListAnimator = null
    setOnClickListener { onClick() }
}

/** On/off look for toggle and choice buttons */
fun Button.setOn(on: Boolean) {
    background = context.box(if (on) GOLD else DARK, if (on) GOLD else 0xFF666677.toInt())
    setTextColor(if (on) Color.BLACK else 0xFFBBBBCC.toInt())
}

fun Context.label(text: String, sizeSp: Float = 16f, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply {
    this.text = text
    setTextColor(color)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    if (bold) typeface = Typeface.DEFAULT_BOLD
    gravity = Gravity.START or Gravity.CENTER_VERTICAL
}
