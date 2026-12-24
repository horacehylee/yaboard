package com.horace.yaboard

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.widget.ImageView
import android.widget.LinearLayout
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout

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

    // Sheet top bar mirroring KeyboardView's toolbar geometry: 48dp slots,
    // 7dp edge pad, settings/emoji/clipboard packed left, mic pinned right,
    // 22dp icons. `active` gets the slot pill so the open panel reads the
    // same as the keyboard toolbar; settings never swaps or moves.
    fun sheetToolbar(
        context: Context,
        theme: KeyboardTheme,
        active: ToolbarAction,
        onAction: (ToolbarAction) -> Unit,
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        // Same band color as KeyboardView's strip: the bar reads as the
        // identical toolbar whether the keyboard or a sheet is open.
        setBackgroundColor(theme.toolbarBg)
        setPadding(dp(context, 7), 0, dp(context, 7), 0)
        for ((action, res) in listOf(
            ToolbarAction.SETTINGS to R.drawable.ic_settings,
            ToolbarAction.EMOJI to R.drawable.ic_emoji,
            ToolbarAction.CLIPBOARD to R.drawable.ic_clipboard,
        )) {
            addView(slot(context, theme, res, active == action) { onAction(action) })
        }
        addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        addView(slot(context, theme, R.drawable.ic_mic, false) { onAction(ToolbarAction.MIC) })
    }

    private fun slot(
        context: Context,
        theme: KeyboardTheme,
        res: Int,
        active: Boolean,
        onClick: () -> Unit,
    ): FrameLayout {
        // Fixed-size icon centered in the slot, matching the size
        // KeyboardView draws (stripHeight * 0.46 ≈ 22dp); bounds tricks on
        // the drawable itself are unreliable.
        val icon = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(context, 22), dp(context, 22), Gravity.CENTER)
            scaleType = ImageView.ScaleType.FIT_CENTER
            imageTintList = ColorStateList.valueOf(if (active) theme.text else theme.hint)
            setImageResource(res)
        }
        return FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 48), dp(context, 48))
            if (active) {
                // Slot pill like the keyboard toolbar: half-slot radius.
                background = GradientDrawable().apply {
                    setColor(theme.pressed)
                    cornerRadius = dp(context, 24).toFloat()
                }
            }
            addView(icon)
            setOnClickListener { onClick() }
        }
    }

}
