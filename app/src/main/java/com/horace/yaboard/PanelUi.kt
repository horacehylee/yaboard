package com.horace.yaboard

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.widget.ImageView
import android.widget.LinearLayout

object PanelUi {
    fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    fun pill(context: Context, color: Int): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = dp(context, 10).toFloat() }

    // Tinted monochrome vector icon (Gboard toolbar style).
    fun icon(context: Context, res: Int, tint: Int): ImageView =
        ImageView(context).apply {
            setImageResource(res)
            imageTintList = ColorStateList.valueOf(tint)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

    // Sized for TextView compound drawables (intrinsic bounds are 24dp).
    fun drawable(context: Context, res: Int, tint: Int, sizeDp: Int): Drawable? {
        val d = context.getDrawable(res)?.mutate()?.apply { setTint(tint) } ?: return null
        d.setBounds(0, 0, dp(context, sizeDp), dp(context, sizeDp))
        return d
    }

    const val BG = 0xFF3C4043.toInt()
    const val TEXT = 0xFFE8EAED.toInt()
    const val HINT = 0xFF9AA0A6.toInt()
    const val ACCENT = 0xFF8AB4F8.toInt()
}
