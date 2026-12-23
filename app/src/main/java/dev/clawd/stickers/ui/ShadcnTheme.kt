package dev.clawd.stickers.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.clawd.stickers.model.StickerEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Shared shadcn/ui Zinc design tokens (adaptive light/dark) and native Android View helpers.
 */
class ShadcnTheme(private val context: Context) {

    val isDark: Boolean
    val bgColor: Int
    val cardBg: Int
    val mutedBg: Int
    val borderColor: Int
    val fgColor: Int
    val mutedFg: Int
    val primaryBg: Int
    val primaryFg: Int
    val secondaryBg: Int
    val secondaryFg: Int
    val okBg: Int
    val okBorder: Int
    val okFg: Int
    val errBg: Int
    val errBorder: Int
    val errFg: Int
    val rippleColor: Int

    init {
        val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        isDark = nightMask == Configuration.UI_MODE_NIGHT_YES
        if (isDark) {
            bgColor = Color.parseColor("#09090B")
            cardBg = Color.parseColor("#111113")
            mutedBg = Color.parseColor("#18181B")
            borderColor = Color.parseColor("#27272A")
            fgColor = Color.parseColor("#FAFAFA")
            mutedFg = Color.parseColor("#A1A1AA")
            primaryBg = Color.parseColor("#FAFAFA")
            primaryFg = Color.parseColor("#18181B")
            secondaryBg = Color.parseColor("#27272A")
            secondaryFg = Color.parseColor("#FAFAFA")
            okBg = Color.parseColor("#052E16")
            okBorder = Color.parseColor("#14532D")
            okFg = Color.parseColor("#4ADE80")
            errBg = Color.parseColor("#2A0A0A")
            errBorder = Color.parseColor("#7F1D1D")
            errFg = Color.parseColor("#FCA5A5")
            rippleColor = Color.parseColor("#33FFFFFF")
        } else {
            bgColor = Color.parseColor("#FFFFFF")
            cardBg = Color.parseColor("#FFFFFF")
            mutedBg = Color.parseColor("#F4F4F5")
            borderColor = Color.parseColor("#E4E4E7")
            fgColor = Color.parseColor("#09090B")
            mutedFg = Color.parseColor("#71717A")
            primaryBg = Color.parseColor("#18181B")
            primaryFg = Color.parseColor("#FAFAFA")
            secondaryBg = Color.parseColor("#F4F4F5")
            secondaryFg = Color.parseColor("#18181B")
            okBg = Color.parseColor("#ECFDF5")
            okBorder = Color.parseColor("#A7F3D0")
            okFg = Color.parseColor("#047857")
            errBg = Color.parseColor("#FEF2F2")
            errBorder = Color.parseColor("#FECACA")
            errFg = Color.parseColor("#B91C1C")
            rippleColor = Color.parseColor("#22000000")
        }
    }

    fun dp(v: Int): Int = Math.round(v * context.resources.displayMetrics.density)

    fun roundedBox(fill: Int, stroke: Int, radiusDp: Int, strokeDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeDp > 0) setStroke(maxOf(1, dp(strokeDp)), stroke)
        }
    }

    fun buttonDrawable(fill: Int, stroke: Int, radiusDp: Int, strokeDp: Int): RippleDrawable {
        val content = roundedBox(fill, stroke, radiusDp, strokeDp)
        val mask = roundedBox(Color.WHITE, Color.TRANSPARENT, radiusDp, 0)
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    fun makeButton(
        text: String,
        primary: Boolean,
        heightDp: Int = 40,
        textSizeSp: Float = 13f
    ): Button {
        return Button(context).apply {
            this.text = text
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            elevation = 0f
            stateListAnimator = null
            minHeight = dp(heightDp)
            minimumHeight = dp(heightDp)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(14), 0, dp(14), 0)
            if (primary) {
                setTextColor(primaryFg)
                background = buttonDrawable(primaryBg, Color.TRANSPARENT, 8, 0)
            } else {
                setTextColor(secondaryFg)
                background = buttonDrawable(cardBg, borderColor, 8, 1)
            }
        }
    }

    /** Must be called AFTER setContentView() so DecorView is non-null. */
    @Suppress("DEPRECATION")
    fun applySystemBars(activity: Activity) {
        val window = activity.window
        window.statusBarColor = bgColor
        window.navigationBarColor = bgColor
        val decor = window.decorView
        if (Build.VERSION.SDK_INT >= 30) {
            val controller = decor.windowInsetsController ?: return
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            controller.setSystemBarsAppearance(if (isDark) 0 else mask, mask)
        }
    }

    fun applyEdgeToEdgePadding(root: View, padHDp: Int, padTopDp: Int, padBottomDp: Int) {
        val pH = dp(padHDp)
        val pT = dp(padTopDp)
        val pB = dp(padBottomDp)
        root.setPadding(pH, pT, pH, pB)
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                v.setPadding(pH + bars.left, pT + bars.top, pH + bars.right, pB + bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(
                    pH + insets.systemWindowInsetLeft,
                    pT + insets.systemWindowInsetTop,
                    pH + insets.systemWindowInsetRight,
                    pB + insets.systemWindowInsetBottom
                )
            }
            insets
        }
    }

    fun showStickerLightbox(
        activity: Activity,
        scope: CoroutineScope,
        sticker: StickerEntry,
        file: File,
        onViewPack: (() -> Unit)? = null
    ) {
        val dialog = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = roundedBox(cardBg, borderColor, 16, 1)
            setPadding(dp(20), dp(20), dp(20), dp(18))
        }

        val previewFrame = FrameLayout(activity).apply {
            background = roundedBox(mutedBg, borderColor, 12, 1)
        }
        val iv = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        previewFrame.addView(iv, FrameLayout.LayoutParams(dp(200), dp(200), Gravity.CENTER))
        card.addView(previewFrame, LinearLayout.LayoutParams(dp(224), dp(224)))

        val sizeKb = if (file.exists()) String.format(Locale.US, "%.1f KB", file.length() / 1024.0) else "—"
        card.addView(TextView(activity).apply {
            text = "${sticker.emoji}  ${sticker.accessibilityText.ifBlank { sticker.imageFile }}"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(fgColor)
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(4))
        })
        card.addView(TextView(activity).apply {
            text = "512×512 · Animated WebP · $sizeKb"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(mutedFg)
            setPadding(0, 0, 0, dp(16))
        })

        var lightboxDrawable: Any? = null
        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (onViewPack != null) {
            val viewPackBtn = makeButton("View Pack →", primary = false, heightDp = 40, textSizeSp = 13f).apply {
                setOnClickListener {
                    dialog.dismiss()
                    onViewPack()
                }
            }
            btnRow.addView(viewPackBtn, LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                rightMargin = dp(8)
            })
        }
        val closeBtn = makeButton("Close", primary = true, heightDp = 40, textSizeSp = 13.5f).apply {
            setOnClickListener { dialog.dismiss() }
        }
        btnRow.addView(closeBtn, LinearLayout.LayoutParams(0, dp(40), 1f))
        card.addView(btnRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        dialog.setOnDismissListener {
            if (Build.VERSION.SDK_INT >= 28 && lightboxDrawable is AnimatedImageDrawable) {
                (lightboxDrawable as AnimatedImageDrawable).stop()
            }
        }
        dialog.setContentView(card)
        dialog.window?.setLayout(
            (activity.resources.displayMetrics.widthPixels * 0.86f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()

        scope.launch {
            val drawable = withContext(Dispatchers.IO) {
                loadAnimatedDrawable(activity, file)
            }
            if (dialog.isShowing && drawable != null) {
                iv.setImageDrawable(drawable)
                if (Build.VERSION.SDK_INT >= 28 && drawable is AnimatedImageDrawable) {
                    drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                    drawable.start()
                    lightboxDrawable = drawable
                }
            }
        }
    }

    companion object {
        fun loadAnimatedDrawable(context: Context, file: File): Drawable? {
            if (!file.exists()) return null
            return try {
                if (Build.VERSION.SDK_INT >= 28) {
                    val src = ImageDecoder.createSource(file)
                    ImageDecoder.decodeDrawable(src)
                } else {
                    val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return null
                    BitmapDrawable(context.resources, bmp)
                }
            } catch (_: Exception) {
                null
            }
        }
    }
}
